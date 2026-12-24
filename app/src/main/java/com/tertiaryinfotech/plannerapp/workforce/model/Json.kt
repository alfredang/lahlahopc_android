package com.tertiaryinfotech.plannerapp.workforce.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Fields this app version does not know. They are read on import and written back on export. */
typealias Extra = Map<String, JsonElement>

val PrettyJson = Json { prettyPrint = true }

fun JsonObject.strOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

fun JsonObject.str(key: String, default: String = ""): String = strOrNull(key) ?: default
fun JsonObject.bool(key: String, default: Boolean): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: default
fun JsonObject.int(key: String, default: Int): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: default
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray) ?: emptyList()
fun JsonObject.objects(key: String): List<JsonObject> = list(key).filterIsInstance<JsonObject>()
fun JsonObject.strings(key: String): List<String> =
    list(key).mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p is JsonNull }?.content }

fun JsonObject.without(vararg known: String): Extra = filterKeys { it !in known }

fun String?.json(): JsonElement = if (this == null) JsonNull else JsonPrimitive(this)
fun List<String>.jsonStrings(): JsonArray = JsonArray(map { JsonPrimitive(it) })

/** Known fields first (in the order given), then the unknown ones that came with the file. */
fun jsonObject(extra: Extra, vararg pairs: Pair<String, JsonElement>): JsonObject {
    val map = LinkedHashMap<String, JsonElement>()
    pairs.forEach { map[it.first] = it.second }
    extra.forEach { (k, v) -> if (k !in map) map[k] = v }
    return JsonObject(map)
}

fun newId(): String = UUID.randomUUID().toString().lowercase()

/** ISO-8601 UTC with seconds, for example 2026-12-24T09:30:00Z. */
fun iso(instant: Instant): String = instant.truncatedTo(ChronoUnit.SECONDS).toString()

fun parseIso(text: String?): Instant? =
    if (text.isNullOrBlank()) null else runCatching { Instant.parse(text) }.getOrNull()
        ?: runCatching { java.time.OffsetDateTime.parse(text).toInstant() }.getOrNull()

fun String.cut(max: Int): String = if (length <= max) this else take(max)
