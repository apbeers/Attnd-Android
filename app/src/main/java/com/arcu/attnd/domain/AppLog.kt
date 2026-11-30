package com.arcu.attnd.domain

import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/**
 * Where [AppLog] records go: logcat + the ring buffer in the app (`data/log/AndroidLogSink`), nothing in
 * JVM unit tests (no sink installed). Also the `android.os.Trace` sections.
 */
interface LogSink {
    fun monoMs(): Long
    fun write(record: LogRecord)
    fun beginSection(name: String) {}
    fun endSection() {}
    fun beginAsyncSection(name: String, cookie: Int) {}
    fun endAsyncSection(name: String, cookie: Int) {}
}

/**
 * The logging facade (record v2, attnd-web docs/shared/logging.md §3): `AppLog.warning(LogEvent.NET_REQUEST_FAILED, "GET … failed",
 * "status" to 500)`. The event comes from the generated catalogue ([LogEvent]), which gives the category and,
 * with [log] (no level), the default level. The level is checked first (nothing is built below [minLevel]);
 * every message and field passes [Redact]; the envelope comes from [LogContext]; the sink writes off the main
 * thread. Pure Kotlin, so data/api and the domain can log too.
 */
object AppLog {
    @Volatile
    var sink: LogSink? = null

    /**
     * Records below this level are dropped before anything is built: [diskLevel], or production's breadcrumb level
     * (`debug`) while error uploads collect breadcrumbs ([setLevels]).
     */
    @Volatile
    var minLevel: LogLevel = DebugMode.RELEASE_LEVEL

    /**
     * Records at this level and above are kept on disk and in logcat (dev builds and debug mode: debug; production:
     * [DebugMode.RELEASE_LEVEL], errors). Records between [minLevel] and this are breadcrumbs in memory only.
     */
    @Volatile
    var diskLevel: LogLevel = DebugMode.RELEASE_LEVEL

    /** Sets [diskLevel] and [minLevel] (with [breadcrumbs], production also captures `debug`+ in memory). */
    fun setLevels(disk: LogLevel, breadcrumbs: Boolean) {
        diskLevel = disk
        minLevel = DebugMode.captureLevel(disk, breadcrumbs)
    }

    /** Dev builds may log what people typed (search, Ask, plan text); production logs lengths only. */
    @Volatile
    var allowText: Boolean = false

    /**
     * Told about a record whose fields miss one of its event's `required` fields (debug builds print a logcat
     * warning; tests fail). Null in production: the server stores such records flagged.
     */
    @Volatile
    var onMissingFields: ((LogEvent, List<String>) -> Unit)? = null

    private val cookies = AtomicInteger(1)

    fun isLoggable(level: LogLevel): Boolean = sink != null && level >= minLevel

    /** At the event's catalogue level. */
    fun log(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(event.defaultLevel, event, msg, fields.toMap())

    fun trace(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(LogLevel.TRACE, event, msg, fields.toMap())
    fun debug(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(LogLevel.DEBUG, event, msg, fields.toMap())
    fun info(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(LogLevel.INFO, event, msg, fields.toMap())
    fun notice(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(LogLevel.NOTICE, event, msg, fields.toMap())
    fun warning(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(LogLevel.WARNING, event, msg, fields.toMap())
    fun error(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(LogLevel.ERROR, event, msg, fields.toMap())
    fun fault(event: LogEvent, msg: String, vararg fields: Pair<String, Any?>) = log(LogLevel.FAULT, event, msg, fields.toMap())

    fun trace(event: LogEvent, msg: String, fields: Map<String, Any?>) = log(LogLevel.TRACE, event, msg, fields)
    fun debug(event: LogEvent, msg: String, fields: Map<String, Any?>) = log(LogLevel.DEBUG, event, msg, fields)
    fun info(event: LogEvent, msg: String, fields: Map<String, Any?>) = log(LogLevel.INFO, event, msg, fields)
    fun notice(event: LogEvent, msg: String, fields: Map<String, Any?>) = log(LogLevel.NOTICE, event, msg, fields)
    fun warning(event: LogEvent, msg: String, fields: Map<String, Any?>) = log(LogLevel.WARNING, event, msg, fields)
    fun error(event: LogEvent, msg: String, fields: Map<String, Any?>) = log(LogLevel.ERROR, event, msg, fields)
    fun fault(event: LogEvent, msg: String, fields: Map<String, Any?>) = log(LogLevel.FAULT, event, msg, fields)

    /**
     * A caught error (`error.caught`): logged in [cat] (the area that caught it) at **error** by default; pass
     * `LogLevel.WARNING` explicitly for a handled, expected failure (offline, a missing optional feature).
     * Fields: `domain` = the exception class, `code` = the HTTP status when it has one, `type` = what kind of
     * failure ([errorKind]), `where`; the envelope's `error` has the same plus the stack.
     */
    fun caught(
        error: Throwable,
        cat: LogCategory,
        where: String,
        level: LogLevel = LogLevel.ERROR,
        fields: Map<String, Any?> = emptyMap(),
    ) {
        if (!isLoggable(level)) return
        val name = error.javaClass.simpleName.ifEmpty { error.javaClass.name }
        val code = errorCode(error)
        val kind = errorKind(error)
        log(
            level, LogEvent.ERROR_CAUGHT,
            "$where: $name${error.message?.let { ": ${it.lineSequence().first().take(MAX_ERROR_MESSAGE)}" } ?: ""}",
            mapOf("domain" to name, "code" to code, "type" to kind, "where" to where) + fields,
            cat = cat,
            error = LogError(type = name, code = code, domain = kind, where = where, stack = frames(error)),
        )
    }

    private const val MAX_ERROR_MESSAGE = 280
    private const val MAX_FRAMES = 40

    /** `com.arcu.attnd.data.EventRepository.refresh(EventRepository.kt:212)`, the top [MAX_FRAMES] (obfuscated in release builds). */
    fun frames(error: Throwable): List<String> = error.stackTrace.take(MAX_FRAMES).map { f ->
        "${f.className}.${f.methodName}(${f.fileName ?: "Unknown"}${if (f.lineNumber >= 0) ":${f.lineNumber}" else ""})"
    }

    /** HTTP status of an `ApiException` (matched by name so the domain needs no data import). */
    private fun errorCode(error: Throwable): Int? =
        if (error.javaClass.simpleName == "ApiException") error.message?.removePrefix("HTTP ")?.toIntOrNull() else null

    /**
     * `timeout`, `offline`, `dns`, `tls`, `cancelled`, `decode`, `http` or `other` (the `error` values of
     * `net.request.failed`; also `type` of `error.caught`). Matched by class name: the domain has no java.net imports.
     */
    fun errorKind(error: Throwable): String {
        val names = generateSequence(error) { it.cause }.take(4).map { it.javaClass.name }.toList()
        return when {
            names.any { it.endsWith("SocketTimeoutException") || it.endsWith("TimeoutCancellationException") } -> "timeout"
            names.any { it.endsWith("UnknownHostException") } -> "dns"
            names.any { it.startsWith("javax.net.ssl.") } -> "tls"
            names.any { it.endsWith("ConnectException") || it.endsWith("NoRouteToHostException") || it.endsWith("SocketException") } -> "offline"
            names.any { it.endsWith("CancellationException") } -> "cancelled"
            names.any { it.endsWith("SerializationException") } || error.message?.startsWith("Malformed") == true -> "decode"
            error.javaClass.simpleName == "ApiException" -> "http"
            else -> "other"
        }
    }

    /**
     * The `error` of a failed API call: [errorKind], except that a host that can't be resolved while the device has
     * no network ([net] `none`) is `offline` (HttpURLConnection fails that way offline; iOS reports `offline` there).
     */
    fun requestErrorKind(error: Throwable, net: String): String =
        errorKind(error).let { if (it == "dns" && net == "none") "offline" else it }

    /**
     * The level of `net.request.failed` (as iOS `APIClient`): `cancelled` debug, `offline` notice (a venue without
     * signal is expected and must not start error uploads), anything else warning.
     */
    fun requestFailedLevel(kind: String): LogLevel = when (kind) {
        "cancelled" -> LogLevel.DEBUG
        "offline" -> LogLevel.NOTICE
        else -> LogLevel.WARNING
    }

    /** The event's `required` fields missing from [fields] (null values count as present: the key is there). */
    fun missingFields(event: LogEvent, fields: Map<String, Any?>): List<String> = event.requiredFields.filter { it !in fields }

    fun log(
        level: LogLevel,
        event: LogEvent,
        msg: String,
        fields: Map<String, Any?> = emptyMap(),
        cat: LogCategory = event.category,
        error: LogError? = null,
    ) {
        val target = sink ?: return
        if (level < minLevel) return
        try {
            onMissingFields?.let { report ->
                val missing = missingFields(event, fields)
                if (missing.isNotEmpty()) report(event, missing)
            }
            val record = LogRecord(
                ts = LogJson.timestamp(Instant.now()),
                monoMs = target.monoMs(),
                seq = 0, // assigned by the ring buffer, in write order
                level = level,
                cat = cat,
                event = event.key,
                msg = Redact.message(msg),
                fields = LogJson.fields(Redact.fields(fields)),
                context = LogContext.snapshot(),
                error = error?.let { it.copy(stack = it.stack.map(Redact::message)) },
            )
            target.write(record)
        } catch (_: Exception) {
            // Not logged: logging must never break the app (and can't log its own failure).
        }
    }

    /**
     * The `name` values of `perf.signpost`: the `android.os.Trace` sections [section] / [asyncSection] open.
     * `perf.hang` reports the one running when the main thread stalled.
     */
    val SIGNPOSTS: List<String> = listOf(
        "launch", "bundle_fetch", "bundle_decode", "bundle_apply", "bundle_save", "planner", "map_first_render", "search_index",
    )

    /**
     * A synchronous `Trace` section (the planner), also logged as `perf.signpost` with its `ms`. [name] is one
     * of [SIGNPOSTS]. The newest open one is [runningSignpost].
     */
    inline fun <T> section(name: String, block: () -> T): T {
        val target = sink
        val started = System.nanoTime()
        val cookie = opened(name)
        target?.beginSection(name)
        try {
            return block()
        } finally {
            target?.endSection()
            closed(cookie)
            signpost(name, (System.nanoTime() - started) / 1_000_000)
        }
    }

    /** Sections still open, by cookie (newest = highest): `perf.hang`'s `signpost` field. */
    private val running = java.util.concurrent.ConcurrentHashMap<Int, String>()

    @PublishedApi
    internal fun opened(name: String): Int = cookies.incrementAndGet().also { running[it] = name }

    @PublishedApi
    internal fun closed(cookie: Int) {
        running.remove(cookie)
    }

    /** The newest Trace section still running on any thread, or null (`perf.hang`). */
    fun runningSignpost(): String? = running.maxByOrNull { it.key }?.value

    /** An async `Trace` section that may cross threads (bundle fetch), also logged as `perf.signpost`. */
    suspend fun <T> asyncSection(name: String, block: suspend () -> T): T {
        val cookie = beginAsync(name)
        try {
            return block()
        } finally {
            endAsync(name, cookie)
        }
    }

    private val asyncStarts = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    fun beginAsync(name: String): Int = opened(name).also {
        asyncStarts[it] = System.nanoTime()
        sink?.beginAsyncSection(name, it)
    }

    /** Ends the section; returns its length in ms. */
    fun endAsync(name: String, cookie: Int): Long {
        sink?.endAsyncSection(name, cookie)
        closed(cookie)
        val ms = asyncStarts.remove(cookie)?.let { (System.nanoTime() - it) / 1_000_000 } ?: 0L
        signpost(name, ms)
        return ms
    }

    fun signpost(name: String, ms: Long) {
        debug(LogEvent.PERF_SIGNPOST, "$name: $ms ms", "name" to name, "ms" to ms)
    }
}
