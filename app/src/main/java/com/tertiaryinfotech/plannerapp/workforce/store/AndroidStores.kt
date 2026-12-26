package com.tertiaryinfotech.plannerapp.workforce.store

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.tertiaryinfotech.plannerapp.data.PlannerDao
import com.tertiaryinfotech.plannerapp.data.PlannerItem
import com.tertiaryinfotech.plannerapp.data.PlannerKind
import com.tertiaryinfotech.plannerapp.data.Project
import com.tertiaryinfotech.plannerapp.workforce.engine.DeviceSettings
import com.tertiaryinfotech.plannerapp.workforce.engine.PlanEntry
import com.tertiaryinfotech.plannerapp.workforce.engine.PlannerPort
import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.engine.RunStep
import com.tertiaryinfotech.plannerapp.workforce.engine.SecretStore
import com.tertiaryinfotech.plannerapp.workforce.model.objects
import com.tertiaryinfotech.plannerapp.workforce.model.str
import com.tertiaryinfotech.plannerapp.workforce.model.strOrNull
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.KeyStore
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secrets encrypted with an AES-256-GCM key that lives in the Android Keystore and never leaves it.
 * Only the ciphertext is stored (in a private preferences file that is excluded from backups).
 * The values are never logged.
 */
class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    @Synchronized
    override fun get(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
            String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
        } catch (e: Exception) {
            null // for example after a restore onto another device: the secret has to be entered again
        }
    }

    @Synchronized
    override fun set(name: String, value: String?) {
        if (value.isNullOrEmpty()) {
            prefs.edit().remove(name).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
    }

    companion object {
        const val FILE = "workforce_secrets"
        private const val ALIAS = "lahlah_workforce_secrets"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
    }
}

class PrefsDeviceSettings(context: Context) : DeviceSettings {
    private val prefs = context.applicationContext.getSharedPreferences("workforce_settings", Context.MODE_PRIVATE)

    override var consent: Boolean
        get() = prefs.getBoolean("consent", false)
        set(value) = prefs.edit().putBoolean("consent", value).apply()

    /** Off by default on phones and tablets. */
    override var runOnThisDevice: Boolean
        get() = prefs.getBoolean("runOnThisDevice", false)
        set(value) = prefs.edit().putBoolean("runOnThisDevice", value).apply()

    override val deviceName: String
        get() = listOf(Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }, Build.MODEL.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android device" }

    override fun baseUrlOverride(provider: Provider): String? = prefs.getString("baseUrl.${provider.id}", null)

    override fun setBaseUrlOverride(provider: Provider, url: String?) {
        val e = prefs.edit()
        if (url.isNullOrBlank()) e.remove("baseUrl.${provider.id}") else e.putString("baseUrl.${provider.id}", url.trim())
        e.apply()
    }

    @Synchronized
    override fun firstSeen(scheduleId: String, now: Instant): Instant {
        val key = "firstSeen.$scheduleId"
        val stored = prefs.getLong(key, 0L)
        if (stored > 0L) return Instant.ofEpochMilli(stored)
        prefs.edit().putLong(key, now.toEpochMilli()).apply()
        return now
    }
}

/** The planner tools work on the same Room table as the planner screens. */
class RoomPlannerPort(private val dao: PlannerDao) : PlannerPort {
    override suspend fun active(): List<PlanEntry> {
        val names = dao.projectsOnce().associate { it.id to it.name }
        return dao.activeItemsOnce().map { PlanEntry(it.title, it.isAppointment, it.date, it.projectId?.let(names::get)) }
    }

    override suspend fun projects(): List<String> = dao.projectsOnce().map { it.name }

    override suspend fun add(entry: PlanEntry) {
        val projectId = entry.project?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            dao.projectsOnce().firstOrNull { it.name.trim().equals(name, ignoreCase = true) }?.id
                ?: Project(name = name).also { dao.insertProject(it) }.id
        }
        dao.insert(
            PlannerItem(
                title = entry.title,
                kindRaw = if (entry.isAppointment) PlannerKind.APPOINTMENT.raw else PlannerKind.TASK.raw,
                date = entry.dateMillis,
                projectId = projectId,
            ),
        )
    }
}

/** Run history on disk (device-local, never exported). */
object RunsJson {
    fun encode(runs: List<RunRecord>): String = JsonArray(runs.map { r ->
        JsonObject(
            linkedMapOf(
                "id" to JsonPrimitive(r.id),
                "parentRunId" to (r.parentRunId?.let { JsonPrimitive(it) } ?: JsonNull),
                "memberId" to JsonPrimitive(r.memberId),
                "origin" to JsonPrimitive(r.origin),
                "input" to JsonPrimitive(r.input),
                "output" to JsonPrimitive(r.output),
                "status" to JsonPrimitive(r.status),
                "error" to JsonPrimitive(r.error),
                "steps" to JsonArray(r.steps.map {
                    JsonObject(
                        linkedMapOf(
                            "at" to JsonPrimitive(it.at), "kind" to JsonPrimitive(it.kind),
                            "title" to JsonPrimitive(it.title), "detail" to JsonPrimitive(it.detail),
                        ),
                    )
                }),
                "startedAt" to JsonPrimitive(r.startedAt),
                "endedAt" to (r.endedAt?.let { JsonPrimitive(it) } ?: JsonNull),
            ),
        )
    }).toString()

    fun decode(text: String): List<RunRecord> = runCatching {
        (Json.parseToJsonElement(text) as JsonArray).filterIsInstance<JsonObject>().map { o ->
            RunRecord(
                id = o.str("id"), parentRunId = o.strOrNull("parentRunId"), memberId = o.str("memberId"),
                origin = o.str("origin"), input = o.str("input"), output = o.str("output"),
                status = o.str("status", RunRecord.FAILED), error = o.str("error"),
                steps = o.objects("steps").map { RunStep(it.str("at"), it.str("kind"), it.str("title"), it.str("detail")) },
                startedAt = o.str("startedAt"), endedAt = o.strOrNull("endedAt"),
            )
        }
    }.getOrDefault(emptyList())
}
