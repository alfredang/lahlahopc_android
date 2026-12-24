package com.tertiaryinfotech.plannerapp.workforce.engine

import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Webhook
import com.tertiaryinfotech.plannerapp.workforce.model.cut
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Outgoing webhooks: one POST when a top-level run ends. 15 s, no retries, never fails the run. */
open class WebhookSender(
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build(),
) {
    /** Null when the POST was accepted, otherwise what went wrong. */
    open fun send(hook: Webhook, secret: String?, body: ByteArray): String? {
        if (!allowed(hook.url)) return "Only https:// addresses are allowed (http://localhost for testing)."
        return try {
            val b = Request.Builder().url(hook.url).post(body.toRequestBody(JSON))
            if (!secret.isNullOrEmpty()) b.header(SIGNATURE_HEADER, signature(body, secret))
            http.newCall(b.build()).execute().use { if (it.code in 200..299) null else "HTTP ${it.code}" }
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }

    companion object {
        const val SIGNATURE_HEADER = "X-LahLah-Signature"
        const val MAX_OUTPUT = 20_000
        private val JSON = "application/json".toMediaType()

        fun allowed(url: String): Boolean {
            val u = url.trim().lowercase()
            if (u.startsWith("https://") && u.length > 8) return true
            return listOf("http://localhost", "http://127.0.0.1").any {
                u == it || u.startsWith("$it/") || u.startsWith("$it:")
            }
        }

        /** `sha256=` + lowercase hex HMAC-SHA256 of the exact body bytes, keyed with the secret. */
        fun signature(body: ByteArray, secret: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return "sha256=" + mac.doFinal(body).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        fun payload(event: String, at: String, agent: Member, run: RunRecord): ByteArray = JsonObject(
            linkedMapOf(
                "event" to JsonPrimitive(event),
                "at" to JsonPrimitive(at),
                "agent" to JsonObject(linkedMapOf("id" to JsonPrimitive(agent.id), "name" to JsonPrimitive(agent.name))),
                "runId" to JsonPrimitive(run.id),
                "origin" to JsonPrimitive(run.origin),
                "input" to JsonPrimitive(run.input),
                "output" to JsonPrimitive(run.output.ifEmpty { run.error }.cut(MAX_OUTPUT)),
            ),
        ).toString().toByteArray(Charsets.UTF_8)
    }
}
