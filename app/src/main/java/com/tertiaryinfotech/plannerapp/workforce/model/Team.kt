package com.tertiaryinfotech.plannerapp.workforce.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

const val SCHEMA = "lahlah.workforce/1"
const val MODE_HUB = "hub"
const val MODE_KANBAN = "kanban"
const val MODE_A2A = "a2a"
const val KIND_AGENT = "agent"
const val KIND_HUMAN = "human"
const val TOOL_PLANNER = "planner"
const val TOOL_BOARD = "board"
val CARD_STATUSES = listOf("triage", "todo", "running", "blocked", "review", "done")
const val MAX_CARDS = 300

data class Company(val name: String = "", val mission: String = "", val extra: Extra = emptyMap()) {
    fun toJson() = jsonObject(extra, "name" to name.json(), "mission" to mission.json())

    companion object {
        fun from(o: JsonObject?) = if (o == null) Company() else
            Company(o.str("name"), o.str("mission"), o.without("name", "mission"))
    }
}

data class ModelRef(
    val provider: String = "anthropic",
    val model: String = "claude-opus-5-6",
    val effort: String = "",
    val extra: Extra = emptyMap(),
) {
    fun toJson() = jsonObject(extra, "provider" to provider.json(), "model" to model.json(), "effort" to effort.json())

    companion object {
        fun from(o: JsonObject?) = if (o == null) ModelRef() else ModelRef(
            o.str("provider", "anthropic"), o.str("model"), o.str("effort"),
            o.without("provider", "model", "effort"),
        )
    }
}

data class Schedule(
    val id: String = newId(),
    val name: String = "",
    val prompt: String = "",
    val enabled: Boolean = true,
    val kind: String = "daily",
    val everyMinutes: Int = 60,
    val time: String = "07:00",
    val weekdays: List<Int> = listOf(1, 2, 3, 4, 5),
    val cron: String = "",
    val lastRunAt: String? = null,
    val extra: Extra = emptyMap(),
) {
    fun toJson() = jsonObject(
        extra,
        "id" to id.json(), "name" to name.json(), "prompt" to prompt.json(),
        "enabled" to JsonPrimitive(enabled), "kind" to kind.json(),
        "everyMinutes" to JsonPrimitive(everyMinutes), "time" to time.json(),
        "weekdays" to JsonArray(weekdays.map { JsonPrimitive(it) }),
        "cron" to cron.json(), "lastRunAt" to lastRunAt.json(),
    )

    companion object {
        fun from(o: JsonObject) = Schedule(
            id = o.str("id"), name = o.str("name"), prompt = o.str("prompt"),
            enabled = o.bool("enabled", true), kind = o.str("kind", "daily"),
            everyMinutes = o.int("everyMinutes", 60), time = o.str("time", "07:00"),
            weekdays = o.list("weekdays").mapNotNull { (it as? JsonPrimitive)?.intOrNull },
            cron = o.str("cron"), lastRunAt = o.strOrNull("lastRunAt"),
            extra = o.without(
                "id", "name", "prompt", "enabled", "kind", "everyMinutes", "time", "weekdays", "cron", "lastRunAt",
            ),
        )
    }
}

data class Webhook(
    val id: String = newId(),
    val name: String = "",
    val enabled: Boolean = true,
    val direction: String = "out",
    val url: String = "",
    val events: List<String> = listOf("run.succeeded", "run.failed"),
    val prompt: String = "",
    val extra: Extra = emptyMap(),
) {
    fun toJson() = jsonObject(
        extra,
        "id" to id.json(), "name" to name.json(), "enabled" to JsonPrimitive(enabled),
        "direction" to direction.json(), "url" to url.json(), "events" to events.jsonStrings(),
        "prompt" to prompt.json(),
    )

    companion object {
        fun from(o: JsonObject) = Webhook(
            id = o.str("id"), name = o.str("name"), enabled = o.bool("enabled", true),
            direction = o.str("direction", "out"), url = o.str("url"), events = o.strings("events"),
            prompt = o.str("prompt"),
            extra = o.without("id", "name", "enabled", "direction", "url", "events", "prompt"),
        )
    }
}

data class Member(
    val id: String = newId(),
    val kind: String = KIND_AGENT,
    val name: String = "",
    val role: String = "",
    val managerId: String? = null,
    val enabled: Boolean = true,
    val systemPrompt: String = "",
    val model: ModelRef = ModelRef(),
    val runner: String = "api",
    val connectorIds: List<String> = emptyList(),
    val builtinTools: List<String> = listOf(TOOL_PLANNER, TOOL_BOARD),
    val skillIds: List<String> = emptyList(),
    val schedules: List<Schedule> = emptyList(),
    val webhooks: List<Webhook> = emptyList(),
    val contact: String = "",
    val updatedAt: String = "",
    val extra: Extra = emptyMap(),
) {
    val isAgent: Boolean get() = kind == KIND_AGENT
    val isHuman: Boolean get() = kind == KIND_HUMAN

    fun toJson() = jsonObject(
        extra,
        "id" to id.json(), "kind" to kind.json(), "name" to name.json(), "role" to role.json(),
        "managerId" to managerId.json(), "enabled" to JsonPrimitive(enabled),
        "systemPrompt" to systemPrompt.json(), "model" to model.toJson(), "runner" to runner.json(),
        "connectorIds" to connectorIds.jsonStrings(), "builtinTools" to builtinTools.jsonStrings(),
        "skillIds" to skillIds.jsonStrings(),
        "schedules" to JsonArray(schedules.map { it.toJson() }),
        "webhooks" to JsonArray(webhooks.map { it.toJson() }),
        "contact" to contact.json(), "updatedAt" to updatedAt.json(),
    )

    companion object {
        fun from(o: JsonObject) = Member(
            id = o.str("id"), kind = o.str("kind", KIND_AGENT), name = o.str("name"), role = o.str("role"),
            managerId = o.strOrNull("managerId")?.takeIf { it.isNotEmpty() },
            enabled = o.bool("enabled", true), systemPrompt = o.str("systemPrompt"),
            model = ModelRef.from(o.obj("model")), runner = o.str("runner", "api"),
            connectorIds = o.strings("connectorIds"), builtinTools = o.strings("builtinTools"),
            skillIds = o.strings("skillIds"),
            schedules = o.objects("schedules").map { Schedule.from(it) },
            webhooks = o.objects("webhooks").map { Webhook.from(it) },
            contact = o.str("contact"), updatedAt = o.str("updatedAt"),
            extra = o.without(
                "id", "kind", "name", "role", "managerId", "enabled", "systemPrompt", "model", "runner",
                "connectorIds", "builtinTools", "skillIds", "schedules", "webhooks", "contact", "updatedAt",
            ),
        )
    }
}

data class Connector(
    val id: String = newId(),
    val name: String = "",
    val url: String = "",
    val enabled: Boolean = true,
    val updatedAt: String = "",
    val extra: Extra = emptyMap(),
) {
    fun toJson() = jsonObject(
        extra, "id" to id.json(), "name" to name.json(), "url" to url.json(),
        "enabled" to JsonPrimitive(enabled), "updatedAt" to updatedAt.json(),
    )

    companion object {
        fun from(o: JsonObject) = Connector(
            o.str("id"), o.str("name"), o.str("url"), o.bool("enabled", true), o.str("updatedAt"),
            o.without("id", "name", "url", "enabled", "updatedAt"),
        )
    }
}

data class Skill(
    val id: String = newId(),
    val name: String = "",
    val description: String = "",
    val instructions: String = "",
    val updatedAt: String = "",
    val extra: Extra = emptyMap(),
) {
    fun toJson() = jsonObject(
        extra, "id" to id.json(), "name" to name.json(), "description" to description.json(),
        "instructions" to instructions.json(), "updatedAt" to updatedAt.json(),
    )

    companion object {
        fun from(o: JsonObject) = Skill(
            o.str("id"), o.str("name"), o.str("description"), o.str("instructions"), o.str("updatedAt"),
            o.without("id", "name", "description", "instructions", "updatedAt"),
        )
    }
}

data class Comment(val by: String = "admin", val at: String = "", val text: String = "", val extra: Extra = emptyMap()) {
    fun toJson() = jsonObject(extra, "by" to by.json(), "at" to at.json(), "text" to text.json())

    companion object {
        fun from(o: JsonObject) = Comment(o.str("by", "admin"), o.str("at"), o.str("text"), o.without("by", "at", "text"))
    }
}

data class Card(
    val id: String = newId(),
    val title: String = "",
    val detail: String = "",
    val status: String = "todo",
    val assigneeId: String? = null,
    val createdBy: String = "admin",
    val parentId: String? = null,
    val comments: List<Comment> = emptyList(),
    val result: String = "",
    val runningOn: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
    val extra: Extra = emptyMap(),
) {
    val id8: String get() = id.take(8)

    fun toJson() = jsonObject(
        extra,
        "id" to id.json(), "title" to title.json(), "detail" to detail.json(), "status" to status.json(),
        "assigneeId" to assigneeId.json(), "createdBy" to createdBy.json(), "parentId" to parentId.json(),
        "comments" to JsonArray(comments.map { it.toJson() }), "result" to result.json(),
        "runningOn" to runningOn.json(), "createdAt" to createdAt.json(), "updatedAt" to updatedAt.json(),
    )

    companion object {
        fun from(o: JsonObject) = Card(
            id = o.str("id"), title = o.str("title"), detail = o.str("detail"), status = o.str("status", "todo"),
            assigneeId = o.strOrNull("assigneeId")?.takeIf { it.isNotEmpty() },
            createdBy = o.str("createdBy", "admin"),
            parentId = o.strOrNull("parentId")?.takeIf { it.isNotEmpty() },
            comments = o.objects("comments").map { Comment.from(it) },
            result = o.str("result"), runningOn = o.str("runningOn"),
            createdAt = o.str("createdAt"), updatedAt = o.str("updatedAt"),
            extra = o.without(
                "id", "title", "detail", "status", "assigneeId", "createdBy", "parentId", "comments", "result",
                "runningOn", "createdAt", "updatedAt",
            ),
        )
    }
}

data class Team(
    val schema: String = SCHEMA,
    val company: Company = Company(),
    val mode: String = MODE_HUB,
    val coordinatorId: String? = null,
    val reviewBeforeDone: Boolean = true,
    val members: List<Member> = emptyList(),
    val connectors: List<Connector> = emptyList(),
    val skills: List<Skill> = emptyList(),
    val cards: List<Card> = emptyList(),
    val extra: Extra = emptyMap(),
) {
    fun toJson(): JsonObject = jsonObject(
        extra,
        "schema" to schema.json(), "company" to company.toJson(), "mode" to mode.json(),
        "coordinatorId" to coordinatorId.json(), "reviewBeforeDone" to JsonPrimitive(reviewBeforeDone),
        "members" to JsonArray(members.map { it.toJson() }),
        "connectors" to JsonArray(connectors.map { it.toJson() }),
        "skills" to JsonArray(skills.map { it.toJson() }),
        "cards" to JsonArray(cards.map { it.toJson() }),
    )

    fun toFileText(): String = PrettyJson.encodeToString(JsonElement.serializer(), toJson())

    fun member(id: String?): Member? = if (id == null) null else members.firstOrNull { it.id == id }
    fun card(idOrId8: String): Card? =
        cards.firstOrNull { it.id == idOrId8 } ?: cards.firstOrNull { it.id8 == idOrId8.take(8) && idOrId8.length >= 8 }

    companion object {
        fun from(o: JsonObject) = Team(
            schema = o.str("schema"),
            company = Company.from(o.obj("company")),
            mode = o.str("mode", MODE_HUB),
            coordinatorId = (o["coordinatorId"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
                ?.takeIf { it.isNotEmpty() },
            reviewBeforeDone = o.bool("reviewBeforeDone", true),
            members = o.objects("members").map { Member.from(it) },
            connectors = o.objects("connectors").map { Connector.from(it) },
            skills = o.objects("skills").map { Skill.from(it) },
            cards = o.objects("cards").map { Card.from(it) },
            extra = o.without(
                "schema", "company", "mode", "coordinatorId", "reviewBeforeDone", "members", "connectors",
                "skills", "cards",
            ),
        )
    }
}
