package com.arcu.attnd.domain

import kotlinx.coroutines.ThreadContextElement
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

/**
 * Where a record's envelope comes from (record v2, attnd-web docs/shared/logging.md §2–3): the process facts, set once
 * at launch ([process]), and the context set at boundaries: the joined event ([eventId]), the screen
 * ([screen], from the selected tab / opened detail / sheet), foreground / background ([state]) and the network
 * ([net], both from `AndroidLogSink`), the debug code ([diag]), the running API call ([reqId], a coroutine
 * context element: [request]), [sessionId] (16 random hex per launch) and [anonId] (16 random hex per calendar
 * month in UTC, [AnonId]). Never a device id, support code or push token. Pure Kotlin, so the domain and data/api can
 * read it; [snapshot] is what every record carries.
 */
object LogContext {
    const val SOURCE = "android"

    /** What doesn't change while the process runs. */
    data class Process(
        val env: String = "dev",
        val app: String = "",
        val build: String = "",
        val os: String = "",
        val model: String = "",
    )

    @Volatile
    var process: Process = Process()

    @Volatile
    var state: String = "bg"

    @Volatile
    var net: String = "none"

    @Volatile
    var screen: String? = null

    @Volatile
    var diag: String? = null

    @Volatile
    var anonId: String? = null

    /** The joined event, read when a record is made (the app reads it from its preferences). */
    @Volatile
    var eventId: () -> Int? = { null }

    /** 16 random hex, new for every process launch. */
    val sessionId: String = newId()

    private val requestId = ThreadLocal<String?>()

    /** The `X-Request-Id` of the API call running on this thread (inside [request]), else null. */
    val reqId: String? get() = requestId.get()

    /** A coroutine context element that makes [reqId] = [id] for every record logged inside it. */
    fun request(id: String): CoroutineContext.Element = RequestElement(id)

    fun snapshot(): RecordContext {
        val p = process
        return RecordContext(
            source = SOURCE,
            env = p.env,
            app = p.app,
            build = p.build,
            os = p.os,
            model = p.model,
            state = state,
            net = net,
            eventId = try {
                eventId()
            } catch (_: Exception) {
                null // Not logged: logging must never fail because the preferences can't be read.
            },
            reqId = reqId,
            sessionId = sessionId,
            anonId = anonId,
            diag = diag,
            screen = screen,
        )
    }

    /** `prod` for a release build talking to the production server, `dev` for everything else. */
    fun env(buildType: String, server: String): String = if (buildType == "release" && server == "attnd.app") "prod" else "dev"

    /** 16 lower-case hex characters. */
    fun newId(random: Random = Random.Default): String = buildString(16) {
        repeat(16) { append(HEX[random.nextInt(16)]) }
    }

    private const val HEX = "0123456789abcdef"

    private class RequestElement(private val id: String) :
        AbstractCoroutineContextElement(Key), ThreadContextElement<String?> {
        companion object Key : CoroutineContext.Key<RequestElement>

        override fun updateThreadContext(context: CoroutineContext): String? {
            val old = requestId.get()
            requestId.set(id)
            return old
        }

        override fun restoreThreadContext(context: CoroutineContext, oldState: String?) {
            requestId.set(oldState)
        }
    }
}

/**
 * The monthly anonymous id (docs/shared/logging.md §2, iOS `AnonymousID`): made on the first launch of each calendar
 * month (UTC) and kept until the month ends; random, never derived from the device id, only ever sent in log uploads.
 */
object AnonId {
    private val SHAPE = Regex("^[0-9a-f]{16}$")

    data class Stored(val id: String, val month: String)

    /** The calendar month (UTC) of [now]: `2026-11`. */
    fun month(now: Instant = Instant.now()): YearMonth = YearMonth.from(now.atOffset(ZoneOffset.UTC))

    /** The id for [month]: the stored one while it is from this month, else a new one (to store). */
    fun resolve(stored: Stored?, month: YearMonth, random: Random = Random.Default): Stored =
        stored?.takeIf { it.month == month.toString() && SHAPE.matches(it.id) }
            ?: Stored(LogContext.newId(random), month.toString())
}
