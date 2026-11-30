package com.arcu.attnd.domain

import java.util.Locale
import kotlin.random.Random

/**
 * Debug mode and log levels (docs/shared/logging.md §3–4). Production (release): [RELEASE_LEVEL] (`error`, `fault`) on
 * disk, the last 50 records at [BREADCRUMB_LEVEL] (`debug`) and above in memory as breadcrumbs, each warning or error
 * uploaded with them (`reason: "error"`), until the user turns on
 * debug logging for [DURATION_MS] (About & support): level `debug` and everything uploaded from the moment it is
 * turned on (no pre-roll of what came before), then back to normal; the
 * expiry is stored, so it survives restarts. Dev builds have one persistent debug code per install and are always in debug mode.
 * The debug code is random per session and never linked to the device id.
 */
object DebugMode {
    const val DURATION_MS = 10 * 60 * 1000L

    /** Crockford base32 (no I, L, O, U). */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val CODE = Regex("^D-[0-9A-HJKMNP-TV-Z]{5}$")

    /** `D-7K3QX`. */
    fun newCode(random: Random = Random.Default): String =
        "D-" + (1..5).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

    fun isValidCode(code: String?): Boolean = code != null && CODE.matches(code)

    /** Production builds keep this level and above on disk (the ring buffer, logcat, "Recent logs"): errors only. */
    val RELEASE_LEVEL = LogLevel.ERROR

    /** Production also captures this level and above in memory, as the breadcrumbs of an error upload (never trace). */
    val BREADCRUMB_LEVEL = LogLevel.DEBUG

    /**
     * The level records are captured at ([AppLog.minLevel]): the disk level, or [BREADCRUMB_LEVEL] when production
     * error uploads collect breadcrumbs ([breadcrumbs]).
     */
    fun captureLevel(diskLevel: LogLevel, breadcrumbs: Boolean): LogLevel =
        if (breadcrumbs && BREADCRUMB_LEVEL < diskLevel) BREADCRUMB_LEVEL else diskLevel

    /** The level records are kept on disk at: dev builds and debug sessions `debug`, otherwise [RELEASE_LEVEL]. */
    fun level(dev: Boolean, session: DebugSession?, nowMs: Long): LogLevel =
        if (dev || session?.isActive(nowMs) == true) LogLevel.DEBUG else RELEASE_LEVEL

    /** Everything uploads only in dev builds or while a debug session runs (production: errors with breadcrumbs). */
    fun uploads(dev: Boolean, session: DebugSession?, nowMs: Long): Boolean = dev || session?.isActive(nowMs) == true

    /** `reason` of an upload. */
    fun reason(dev: Boolean): String = if (dev) "dev" else "debug_mode"
}

/** One production debug session (or, with [expiresAtMs] = [Long.MAX_VALUE], a dev build's permanent one). */
data class DebugSession(val code: String, val startedAtMs: Long, val expiresAtMs: Long) {
    fun isActive(nowMs: Long): Boolean = nowMs in startedAtMs until expiresAtMs

    /** Records from here on are uploaded: the session start, nothing from before (dev: everything). */
    val uploadFromMs: Long get() = if (expiresAtMs == Long.MAX_VALUE) 0L else startedAtMs

    /** Countdown `9:41` (minutes:seconds, rounded up), "0:00" once over. */
    fun remainingText(nowMs: Long): String {
        val left = ((expiresAtMs - nowMs).coerceAtLeast(0) + 999) / 1000
        return String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60)
    }

    companion object {
        fun start(code: String, nowMs: Long) = DebugSession(code, nowMs, nowMs + DebugMode.DURATION_MS)

        fun permanent(code: String) = DebugSession(code, 0L, Long.MAX_VALUE)

        /** Stored as `code|start|expiry`; null when unreadable. */
        fun decode(text: String?): DebugSession? {
            val parts = text?.split('|') ?: return null
            if (parts.size != 3 || !DebugMode.isValidCode(parts[0])) return null
            val start = parts[1].toLongOrNull() ?: return null
            val end = parts[2].toLongOrNull() ?: return null
            return if (end > start) DebugSession(parts[0], start, end) else null
        }
    }

    fun encode(): String = "$code|$startedAtMs|$expiresAtMs"
}
