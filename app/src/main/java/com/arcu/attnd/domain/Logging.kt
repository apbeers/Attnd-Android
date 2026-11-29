package com.arcu.attnd.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Diagnostics log levels (logging spec §1; numeric 0–6, identical on iOS, Android and attnd-web).
 * [wire] is the JSON value of `level`.
 */
enum class LogLevel(val wire: String) {
    TRACE("trace"), DEBUG("debug"), INFO("info"), NOTICE("notice"), WARNING("warning"), ERROR("error"), FAULT("fault");

    val number: Int get() = ordinal

    companion object {
        fun parse(value: String?): LogLevel? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * Log categories (attnd-web `diagnostics/log_catalogue.json` → `categories`): the app logs the first 16; `server`,
 * `task`, `ext`, `db`, `mail` and `browser` exist so the generated [LogEvent] catalogue and records from other
 * sources decode. [wire] is the JSON `cat` and the logcat tag suffix.
 */
enum class LogCategory(val wire: String) {
    NET("net"), PUSH("push"), BACKGROUND("background"), LIVE("live"), LOCATION("location"), MAP("map"),
    PLANNER("planner"), ASSISTANT("assistant"), SEARCH("search"), STORAGE("storage"), UI("ui"), PERF("perf"),
    AUTH("auth"), LIFECYCLE("lifecycle"), LOGGING("logging"), TICKETS("tickets"),
    SERVER("server"), TASK("task"), EXT("ext"), DB("db"), MAIL("mail"), BROWSER("browser");

    /** `android.util.Log` tag, e.g. `Attnd/net` (≤ 23 characters). */
    val tag: String get() = "Attnd/$wire"

    companion object {
        fun parse(value: String?): LogCategory? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * What a record carries besides its call-site parts (record v2 envelope, docs/shared/logging.md §2): the process facts
 * (`source`, `env`, `app`, `build`, `os`, `model`) and the context at the moment it was logged (`state`, `net`,
 * `event_id`, `req_id`, `session_id`, `anon_id`, `diag`, `screen`). Built by [LogContext.snapshot].
 */
data class RecordContext(
    val source: String = LogContext.SOURCE,
    /** `prod` (a release build on attnd.app) or `dev`. */
    val env: String = "dev",
    val app: String = "",
    val build: String = "",
    val os: String = "",
    val model: String = "",
    /** `fg` or `bg`. */
    val state: String = "bg",
    /** `wifi`, `cell`, `none` or `other`. */
    val net: String = "none",
    val eventId: Int? = null,
    /** The API call running when the record was made (`X-Request-Id`). */
    val reqId: String? = null,
    /** 16 random hex per process launch. */
    val sessionId: String? = null,
    /** 16 random hex per calendar month (never derived from the device id). */
    val anonId: String? = null,
    /** The debug code (`D-XXXXX`) while a debug session runs (always in dev builds). */
    val diag: String? = null,
    /** The tab, detail or sheet on screen (`schedule`, `location`, `search`…). */
    val screen: String? = null,
)

/**
 * The envelope's `error` object (errors only): [type] = the exception class, [code] = an HTTP status, [domain] =
 * the kind of failure ([AppLog.errorKind]), [where] = the code that caught it, [stack] = frames (≤ 40, ours first).
 */
data class LogError(
    val type: String,
    val code: Int? = null,
    val domain: String? = null,
    val where: String? = null,
    val stack: List<String> = emptyList(),
)

/** One diagnostics record (`v` = 2), stored as one JSON line in the ring buffer and uploaded as is. */
data class LogRecord(
    val ts: String,
    val monoMs: Long,
    val seq: Long,
    val level: LogLevel,
    val cat: LogCategory,
    val event: String,
    val msg: String,
    val fields: JsonObject = JsonObject(emptyMap()),
    val context: RecordContext = RecordContext(),
    val error: LogError? = null,
) {
    val isError: Boolean get() = level >= LogLevel.ERROR

    /** Epoch millis of [ts], or 0 when it can't be read. */
    val epochMillis: Long get() = try {
        Instant.parse(ts).toEpochMilli()
    } catch (_: Exception) {
        0L // Not logged: a stored line with a bad time sorts first.
    }
}

/**
 * The JSON line format (record v2, the catalogue's `envelope`). Lenient: unknown keys are ignored, a line that
 * can't be read is skipped, and v1 lines an older build left in the ring buffer still decode.
 */
object LogJson {
    const val VERSION = LogCatalogue.RECORD_VERSION

    private val json = Json { ignoreUnknownKeys = true }

    private val TS_FORMAT: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT

    /** `2026-11-15T19:04:12.381Z` (always milliseconds). */
    fun timestamp(at: Instant): String {
        val millis = at.truncatedTo(ChronoUnit.MILLIS)
        val text = TS_FORMAT.format(millis)
        // ISO_INSTANT drops a zero fraction; keep the width fixed.
        return if (millis.nano == 0) text.removeSuffix("Z") + ".000Z" else text
    }

    /** One record as a JSON line; [crumb] marks a line sent only as context before an error (production uploads). */
    fun encode(record: LogRecord, crumb: Boolean = false): String = buildJsonObject {
        put("v", VERSION)
        put("ts", record.ts)
        put("mono_ms", record.monoMs)
        put("seq", record.seq)
        put("level", record.level.wire)
        put("cat", record.cat.wire)
        put("event", record.event)
        put("msg", record.msg)
        put("f", record.fields)
        record.error?.let { e ->
            put("error", buildJsonObject {
                put("type", e.type)
                e.code?.let { put("code", it) }
                e.domain?.let { put("domain", it) }
                e.where?.let { put("where", it) }
                if (e.stack.isNotEmpty()) put("stack", JsonArray(e.stack.map(::JsonPrimitive)))
            })
        }
        val c = record.context
        put("source", c.source)
        put("env", c.env)
        put("app", c.app)
        put("build", c.build)
        put("os", c.os)
        put("model", c.model)
        put("state", c.state)
        put("net", c.net)
        // Optional keys are omitted when unknown.
        c.eventId?.let { put("event_id", it) }
        c.reqId?.let { put("req_id", it) }
        c.sessionId?.let { put("session_id", it) }
        c.anonId?.let { put("anon_id", it) }
        c.diag?.let { put("diag", it) }
        c.screen?.let { put("screen", it) }
        if (crumb) put("crumb", true)
    }.toString()

    fun decode(line: String): LogRecord? = try {
        val o = json.parseToJsonElement(line).jsonObject
        LogRecord(
            ts = o.string("ts") ?: return null,
            monoMs = (o["mono_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            seq = (o["seq"] as? JsonPrimitive)?.longOrNull ?: 0L,
            level = LogLevel.parse(o.string("level")) ?: return null,
            cat = LogCategory.parse(o.string("cat")) ?: return null,
            event = o.string("event") ?: return null,
            msg = o.string("msg").orEmpty(),
            fields = o["f"] as? JsonObject ?: JsonObject(emptyMap()),
            context = RecordContext(
                source = o.string("source") ?: LogContext.SOURCE,
                env = o.string("env") ?: "dev",
                app = o.string("app").orEmpty(),
                build = o.string("build").orEmpty(),
                os = o.string("os").orEmpty(),
                model = o.string("model").orEmpty(),
                state = o.string("state") ?: "bg",
                net = o.string("net") ?: "none",
                eventId = (o["event_id"] as? JsonPrimitive)?.intOrNull,
                reqId = o.string("req_id"),
                sessionId = o.string("session_id"),
                anonId = o.string("anon_id"),
                diag = o.string("diag"),
                screen = o.string("screen"),
            ),
            error = (o["error"] as? JsonObject)?.let { e ->
                LogError(
                    type = e.string("type") ?: "",
                    code = (e["code"] as? JsonPrimitive)?.intOrNull,
                    domain = e.string("domain"),
                    where = e.string("where"),
                    stack = (e["stack"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                )
            },
        )
    } catch (_: Exception) {
        null // Not logged: an unreadable line in the ring buffer is skipped.
    }

    /** A field map from call sites: strings, numbers, booleans and null; anything else as its text. */
    fun fields(values: Map<String, Any?>): JsonObject = JsonObject(values.mapValues { (_, v) -> element(v) })

    fun element(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is Enum<*> -> JsonPrimitive(value.name.lowercase())
        else -> JsonPrimitive(value.toString())
    }

    /** One field as text for the log viewer (`status=304`). */
    fun fieldText(value: JsonElement): String = when (value) {
        is JsonPrimitive -> value.contentOrNull ?: value.booleanOrNull?.toString() ?: "null"
        else -> value.toString()
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/** Log viewer filters (spec §2: level, category, text, errors only). Pure, so the viewer and its tests agree. */
data class LogFilter(
    val minLevel: LogLevel = LogLevel.TRACE,
    val categories: Set<LogCategory> = emptySet(),
    val text: String = "",
    val errorsOnly: Boolean = false,
) {
    fun matches(record: LogRecord): Boolean {
        if (errorsOnly && !record.isError) return false
        if (record.level < minLevel) return false
        if (categories.isNotEmpty() && record.cat !in categories) return false
        val needle = text.trim()
        if (needle.isEmpty()) return true
        return record.event.contains(needle, ignoreCase = true) ||
            record.msg.contains(needle, ignoreCase = true) ||
            record.fields.entries.any { (k, v) -> k.contains(needle, true) || LogJson.fieldText(v).contains(needle, true) }
    }

    /** Newest first, at most [limit]. */
    fun apply(records: List<LogRecord>, limit: Int = 2_000): List<LogRecord> =
        records.asReversed().asSequence().filter(::matches).take(limit).toList()
}
