package com.arcu.attnd.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Who is uploading: the same on every batch and report (spec §5; no device id). */
data class DiagnosticsSource(val app: String, val build: String, val os: String, val model: String)

/**
 * API-013 log uploads (`POST /api/v2/diagnostics/logs/`): batches of at most [MAX_ENTRIES] records whose
 * JSON stays under [MAX_RAW_BYTES] (the server takes ≤ 256 KB as sent and 2 MB decompressed; gzip shrinks
 * log lines about 8×, so 1 MB raw stays well below both), and the Retry-After rules.
 */
object LogUpload {
    const val MAX_ENTRIES = 500
    const val MAX_RAW_BYTES = 1_000_000

    /** Between uploads in a production debug session (API_V2.md: every ~10 s). */
    const val INTERVAL_MS = 10_000L

    /** Dev builds: every ~30 s, or sooner once [DEV_BATCH_RECORDS] are waiting. */
    const val DEV_INTERVAL_MS = 30_000L
    const val DEV_BATCH_RECORDS = 200

    /** After a failure without Retry-After. */
    const val BACKOFF_MS = 60_000L

    /** Retry-After is honoured up to this long. */
    const val MAX_RETRY_AFTER_MS = 60 * 60 * 1000L

    /** Splits JSON [lines] (in order) into batches by count and size; a single oversized line is dropped. */
    fun batches(lines: List<String>, maxEntries: Int = MAX_ENTRIES, maxBytes: Int = MAX_RAW_BYTES): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var bytes = 0
        for (line in lines) {
            val size = line.length + 1
            if (size > maxBytes) continue
            if (current.size >= maxEntries || bytes + size > maxBytes) {
                if (current.isNotEmpty()) out += current
                current = mutableListOf()
                bytes = 0
            }
            current += line
            bytes += size
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    /**
     * The v2 request body (API-032, docs/shared/logging.md §4); [lines] are records already encoded by [LogJson].
     * [session] is the debug code (`dev` / `debug_mode`), null for `error` uploads, which carry [anonId] instead.
     */
    fun body(
        reason: String,
        session: String?,
        anonId: String?,
        sessionId: String,
        env: String,
        source: DiagnosticsSource,
        lines: List<String>,
    ): String = buildString {
        append("{\"v\":").append(LogCatalogue.RECORD_VERSION)
        append(",\"source\":\"").append(LogContext.SOURCE).append('"')
        append(",\"platform\":\"android\"")
        append(",\"env\":").append(JsonPrimitive(env))
        append(",\"reason\":").append(JsonPrimitive(reason))
        anonId?.let { append(",\"anon_id\":").append(JsonPrimitive(it)) }
        append(",\"session_id\":").append(JsonPrimitive(sessionId))
        append(",\"app\":").append(JsonPrimitive(source.app))
        append(",\"build\":").append(JsonPrimitive(source.build))
        append(",\"os\":").append(JsonPrimitive(source.os))
        append(",\"model\":").append(JsonPrimitive(source.model))
        session?.let { append(",\"session\":").append(JsonPrimitive(it)) }
        append(",\"entries\":[")
        lines.forEachIndexed { i, line ->
            if (i > 0) append(',')
            append(line)
        }
        append("]}")
    }

    /** `Retry-After` as seconds or an HTTP date → milliseconds to wait (1 s … 1 h), or [fallbackMs]. */
    fun retryAfterMs(header: String?, now: Instant, fallbackMs: Long = BACKOFF_MS): Long {
        val value = header?.trim().orEmpty()
        val ms = value.toLongOrNull()?.times(1000)
            ?: try {
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now.toEpochMilli()
            } catch (_: Exception) {
                null // Not logged: an unreadable Retry-After means the usual back-off.
            }
            ?: return fallbackMs
        return ms.coerceIn(1_000, MAX_RETRY_AFTER_MS)
    }
}

/**
 * Production error uploads (docs/shared/logging.md §4, `reason: "error"`): a record at warning or above
 * ([triggers]) is sent with up to [LogCatalogue.BREADCRUMBS] records before it, marked `crumb: true`. Pure and
 * not thread-safe (the uploader synchronises): [add] every written record in order, [take] what is due.
 * Records from after an error wait as the next error's crumbs; each record is sent at most once.
 */
class ErrorBatcher(private val crumbs: Int = LogCatalogue.BREADCRUMBS, private val maxPending: Int = MAX_PENDING) {
    private val recent = ArrayDeque<LogRecord>()
    private val pending = ArrayList<Pair<LogRecord, Boolean>>()

    val hasPending: Boolean get() = pending.isNotEmpty()

    /** Adds one written record; true when it is an error to upload. */
    fun add(record: LogRecord): Boolean {
        if (!triggers(record)) {
            recent.addLast(record)
            while (recent.size > crumbs) recent.removeFirst()
            return false
        }
        recent.forEach { pending += it to true }
        recent.clear()
        pending += record to false
        // Offline for a long time: keep the newest (the oldest crumbs go first).
        while (pending.size > maxPending) pending.removeAt(0)
        return true
    }

    /** Everything due, oldest first (record to crumb), and forgets it. */
    fun take(): List<Pair<LogRecord, Boolean>> = pending.toList().also { pending.clear() }

    /** A failed upload: the records go back in front of anything newer. */
    fun putBack(entries: List<Pair<LogRecord, Boolean>>) {
        pending.addAll(0, entries)
        while (pending.size > maxPending) pending.removeAt(0)
    }

    companion object {
        const val MAX_PENDING = 500

        /** Warning or above, except the logging system's own lines (an upload failing must not upload). */
        fun triggers(record: LogRecord): Boolean = record.level >= LogLevel.WARNING && record.cat != LogCategory.LOGGING
    }
}

/**
 * At most [MAX_PER_HOUR] error uploads per hour (docs/shared/logging.md §4): a fixed window from the first upload,
 * stored as `start|count` so a restart doesn't reset it.
 */
data class ErrorUploadBudget(val windowStartMs: Long = 0L, val count: Int = 0) {
    /** Whether one more upload may go at [nowMs], and the budget after it. */
    fun spend(nowMs: Long): Pair<Boolean, ErrorUploadBudget> {
        val fresh = nowMs - windowStartMs >= HOUR_MS || nowMs < windowStartMs
        val current = if (fresh) ErrorUploadBudget(nowMs, 0) else this
        return if (current.count >= MAX_PER_HOUR) false to current else true to current.copy(count = current.count + 1)
    }

    /** When the window allows the next upload. */
    fun nextAllowedMs(nowMs: Long): Long = if (count >= MAX_PER_HOUR && nowMs - windowStartMs < HOUR_MS) windowStartMs + HOUR_MS else nowMs

    fun encode(): String = "$windowStartMs|$count"

    companion object {
        const val MAX_PER_HOUR = 20
        const val HOUR_MS = 60 * 60 * 1000L

        fun decode(text: String?): ErrorUploadBudget {
            val parts = text?.split('|')?.takeIf { it.size == 2 } ?: return ErrorUploadBudget()
            return ErrorUploadBudget(parts[0].toLongOrNull() ?: 0L, parts[1].toIntOrNull()?.coerceAtLeast(0) ?: 0)
        }
    }
}

/** What kind of exit `ApplicationExitInfo` reported, as the server's report `kind`. */
enum class ExitKind(val wire: String) { CRASH("crash"), ANR("anr"), LOW_MEMORY("low_memory"), EXIT("exit") }

/**
 * One anonymous crash / ANR / low-memory exit found at the next launch (`POST /api/v2/diagnostics/reports/`,
 * spec §6). [stack] is the Java stack saved by the crash handler or the ANR thread dump, still obfuscated
 * in release builds (the server retraces it with the build's mapping); redacted like log text.
 */
data class ExitReport(
    val kind: ExitKind,
    val occurredAtMs: Long,
    val reason: String,
    val description: String?,
    val foreground: Boolean,
    val pssKb: Long?,
    val rssKb: Long?,
    val stack: String?,
    val exceptionType: String? = null,
    val exceptionMessage: String? = null,
    val diag: String? = null,
)

object ExitReports {
    const val MAX_STACK = 120 * 1024
    const val MAX_PER_REQUEST = 20

    /** Reports older than this are not sent any more (API_V2.md: drop them after 7 days). */
    const val MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L
    private const val MAX_EXCEPTION_MESSAGE = 280
    private const val MAX_LINE = 1_000

    /** ANR traces start with every thread; keep the start (the main thread comes first). */
    fun trimStack(text: String?): String? = text?.takeIf { it.isNotBlank() }?.let {
        val cut = if (it.length > MAX_STACK) it.take(MAX_STACK) + "\n… (truncated)" else it
        cut.lineSequence().joinToString("\n") { line -> Redact.message(line.take(MAX_LINE)) }
    }

    /** Exits newer than [lastReportedMs] and at most 7 days old, oldest first, at most [MAX_PER_REQUEST] (the newest). */
    fun newSince(reports: List<ExitReport>, lastReportedMs: Long, nowMs: Long = Long.MAX_VALUE): List<ExitReport> =
        reports.filter { it.occurredAtMs > lastReportedMs && (nowMs == Long.MAX_VALUE || nowMs - it.occurredAtMs <= MAX_AGE_MS) }
            .sortedBy { it.occurredAtMs }.takeLast(MAX_PER_REQUEST)

    /** "java.lang.IllegalStateException: boom" from the first line of a Java stack. */
    fun exception(stack: String?): Pair<String, String?>? {
        val first = stack?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: return null
        if (first.startsWith("at ") || first.startsWith("\"") || first.startsWith("-----")) return null
        val type = first.substringBefore(':').trim()
        if (type.isEmpty() || type.contains(' ')) return null
        val message = first.substringAfter(':', "").trim().take(MAX_EXCEPTION_MESSAGE).takeIf { it.isNotEmpty() }
        return type to message
    }

    fun body(source: DiagnosticsSource, reports: List<ExitReport>): String = buildJsonObject {
        put("platform", "android")
        put("app", source.app)
        put("build", source.build)
        put("os", source.os)
        put("model", source.model)
        put("reports", JsonArray(reports.map { report(it) }))
    }.toString()

    private fun report(r: ExitReport): JsonObject = buildJsonObject {
        put("kind", r.kind.wire)
        put("occurred_at", LogJson.timestamp(Instant.ofEpochMilli(r.occurredAtMs)))
        put("reason", r.reason)
        val summary = listOfNotNull(r.exceptionType, r.exceptionMessage?.let(Redact::message)).joinToString(": ")
            .ifEmpty { r.description?.let(Redact::message) ?: r.reason }
        put("summary", summary.take(500))
        if (r.exceptionType != null) {
            put("exception", buildJsonObject {
                put("type", r.exceptionType)
                r.exceptionMessage?.let { put("message", Redact.message(it)) }
            })
        }
        r.stack?.let { put("stack", it) }
        put("payload", buildJsonObject {
            put("foreground", r.foreground)
            r.description?.let { put("description", Redact.message(it)) }
            r.pssKb?.let { put("pss_kb", it) }
            r.rssKb?.let { put("rss_kb", it) }
        })
        r.diag?.let { put("diag", it) }
    }
}
