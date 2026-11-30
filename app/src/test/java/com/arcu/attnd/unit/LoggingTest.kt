package com.arcu.attnd.unit

import com.arcu.attnd.domain.AnonId
import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.DebugMode
import com.arcu.attnd.domain.DebugSession
import com.arcu.attnd.domain.LogCategory
import com.arcu.attnd.domain.LogContext
import com.arcu.attnd.domain.LogError
import com.arcu.attnd.domain.LogEvent
import com.arcu.attnd.domain.LogFilter
import com.arcu.attnd.domain.LogJson
import com.arcu.attnd.domain.LogLevel
import com.arcu.attnd.domain.LogRecord
import com.arcu.attnd.domain.LogSink
import com.arcu.attnd.domain.RecordContext
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import kotlin.random.Random

/** Record format v2 (attnd-web docs/shared/logging.md): the envelope, levels, the facade, the viewer filter and debug mode. */
class LoggingTest {

    private val context = RecordContext(
        source = "android", env = "prod", app = "2.0.131", build = "131000", os = "Android 16", model = "Google Pixel 9",
        state = "fg", net = "wifi", eventId = 5, reqId = "0123456789abcdef", sessionId = "1b7e00000000aaaa",
        anonId = "9f2c41d07a3b5e68", diag = "D-7K3QX", screen = "schedule",
    )

    private fun record(
        level: LogLevel = LogLevel.DEBUG,
        cat: LogCategory = LogCategory.NET,
        event: String = LogEvent.NET_REQUEST_FINISHED.key,
        msg: String = "GET /api/v2/events/{id}/bundle/ 304 in 182 ms",
        fields: JsonObject = LogJson.fields(mapOf("status" to 304, "ms" to 182, "cache" to true, "path" to "/api/v2/events/{id}/bundle/")),
        seq: Long = 4182,
    ) = LogRecord("2026-11-15T19:04:12.381Z", 523101, seq, level, cat, event, msg, fields, context)

    @After
    fun tearDown() {
        AppLog.sink = null
        AppLog.minLevel = DebugMode.RELEASE_LEVEL
        AppLog.diskLevel = DebugMode.RELEASE_LEVEL
        AppLog.allowText = false
        AppLog.onMissingFields = null
    }

    // ── Record format ────────────────────────────────────────────────────────

    @Test
    fun encode_writesTheV2Envelope_inTheCataloguesKeys() {
        val json = Json.parseToJsonElement(LogJson.encode(record())).jsonObject
        assertEquals(
            listOf(
                "v", "ts", "mono_ms", "seq", "level", "cat", "event", "msg", "f", "source", "env", "app", "build", "os", "model",
                "state", "net", "event_id", "req_id", "session_id", "anon_id", "diag", "screen",
            ),
            json.keys.toList(),
        )
        assertEquals(2, json["v"]!!.jsonPrimitive.content.toInt())
        assertEquals("android", json["source"]!!.jsonPrimitive.content)
        assertEquals("debug", json["level"]!!.jsonPrimitive.content)
        assertEquals("net", json["cat"]!!.jsonPrimitive.content)
        assertEquals("304", json["f"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        assertEquals("5", json["event_id"]!!.jsonPrimitive.content)
        // Every key is one of the catalogue's envelope keys (user_id and task are the server's).
        val envelope = LogCatalogueTest.catalogue()["envelope"]!!.jsonArray.map { it.jsonObject["key"]!!.jsonPrimitive.content }.toSet()
        val withError = Json.parseToJsonElement(
            LogJson.encode(record().copy(error = LogError("IOException", 503, "http", "join", listOf("a.b(C.kt:1)"))), crumb = true),
        ).jsonObject
        assertTrue(withError.keys.toString(), envelope.containsAll(withError.keys))
        assertEquals("true", withError["crumb"]!!.jsonPrimitive.content)
        assertEquals("IOException", withError["error"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun encodeDecode_roundTrips() {
        val original = record()
        assertEquals(original, LogJson.decode(LogJson.encode(original)))
        val withError = record().copy(error = LogError("IOException", 503, "http", "join", listOf("a.b(C.kt:1)")))
        assertEquals(withError, LogJson.decode(LogJson.encode(withError)))
    }

    @Test
    fun encode_omitsUnknownContext() {
        val bare = record().copy(context = context.copy(eventId = null, diag = null, reqId = null, screen = null))
        val json = Json.parseToJsonElement(LogJson.encode(bare)).jsonObject
        listOf("event_id", "diag", "req_id", "screen", "crumb", "error").forEach { assertFalse(it, it in json) }
    }

    @Test
    fun decode_readsV1LinesAnOlderBuildLeft() {
        val v1 = """{"v":1,"ts":"2026-11-15T19:04:12.381Z","mono_ms":5,"seq":9,"level":"info","cat":"net","event":"net.reachability",""" +
            """"msg":"m","f":{},"app":"2.0.1","build":"1","os":"Android 16","model":"x","state":"fg","net":"wifi","event_id":null}"""
        val r = LogJson.decode(v1)!!
        assertEquals(9L, r.seq)
        assertNull(r.context.eventId)
        assertNull(r.context.sessionId)
    }

    @Test
    fun decode_isLenient() {
        assertNull(LogJson.decode("not json"))
        assertNull(LogJson.decode("""{"v":2,"ts":"2026-11-15T19:04:12.381Z","level":"loud","cat":"net","event":"a.b","msg":""}"""))
        val minimal = LogJson.decode("""{"v":2,"ts":"2026-11-15T19:04:12.381Z","level":"error","cat":"ui","event":"ui.screen","extra":[1]}""")
        assertNotNull(minimal)
        assertEquals(LogLevel.ERROR, minimal!!.level)
        assertEquals("", minimal.msg)
        assertEquals(0L, minimal.seq)
    }

    @Test
    fun timestamp_alwaysHasMilliseconds() {
        assertEquals("2026-11-15T19:04:12.000Z", LogJson.timestamp(Instant.parse("2026-11-15T19:04:12Z")))
        assertEquals("2026-11-15T19:04:12.381Z", LogJson.timestamp(Instant.parse("2026-11-15T19:04:12.381456Z")))
    }

    @Test
    fun levels_areNumberedZeroToSix_andCategoriesAreTheCatalogues() {
        assertEquals(listOf("trace", "debug", "info", "notice", "warning", "error", "fault"), LogLevel.entries.map { it.wire })
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), LogLevel.entries.map { it.number })
        val catalogue = LogCatalogueTest.catalogue()
        val levels = catalogue["levels"]!!.jsonObject
        LogLevel.entries.forEach { assertEquals(it.wire, it.number, levels[it.wire]!!.jsonPrimitive.content.toInt()) }
        assertEquals(catalogue["categories"]!!.jsonObject.keys, LogCategory.entries.map { it.wire }.toSet())
        LogCategory.entries.forEach { assertTrue(it.tag, it.tag.length <= 23) }
    }

    @Test
    fun signposts_areLogEventsNames_andTheRunningOneIsReported() {
        assertEquals(
            listOf("launch", "bundle_fetch", "bundle_decode", "bundle_apply", "bundle_save", "planner", "map_first_render", "search_index"),
            AppLog.SIGNPOSTS,
        )
        assertNull(AppLog.runningSignpost())
        val inner = AppLog.section("bundle_apply") { AppLog.runningSignpost() }
        assertEquals("bundle_apply", inner)
        val cookie = AppLog.beginAsync("bundle_fetch")
        assertEquals("bundle_fetch", AppLog.runningSignpost())
        AppLog.section("bundle_decode") { assertEquals("bundle_decode", AppLog.runningSignpost()) }
        assertEquals("bundle_fetch", AppLog.runningSignpost())
        AppLog.endAsync("bundle_fetch", cookie)
        assertNull(AppLog.runningSignpost())
    }

    // ── Facade ───────────────────────────────────────────────────────────────

    private class MemorySink : LogSink {
        val records = mutableListOf<LogRecord>()
        override fun monoMs() = 42L
        override fun write(record: LogRecord) {
            records += record
        }
    }

    @Test
    fun facade_dropsBelowTheLevel_andRedacts() {
        val sink = MemorySink()
        AppLog.sink = sink
        AppLog.minLevel = LogLevel.WARNING
        AppLog.debug(LogEvent.NET_REQUEST_STARTED, "dropped")
        AppLog.warning(
            LogEvent.PUSH_TOKEN, "token for someone@example.com",
            "kind" to "fcm", "push_token" to "abc", "path" to "https://attnd.app/api/v2/events/12/bundle/?q=x",
        )
        assertEquals(1, sink.records.size)
        val r = sink.records.single()
        assertEquals("push.token", r.event)
        assertEquals("the catalogue's category", LogCategory.PUSH, r.cat)
        assertEquals("token for [email]", r.msg)
        assertFalse("push_token" in r.fields)
        assertEquals(JsonPrimitive("/api/v2/events/{id}/bundle/"), r.fields["path"])
        assertEquals(42L, r.monoMs)
    }

    @Test
    fun facade_withoutALevel_usesTheCataloguesDefault() {
        val sink = MemorySink()
        AppLog.sink = sink
        AppLog.minLevel = LogLevel.TRACE
        AppLog.log(LogEvent.NET_REQUEST_FAILED, "GET failed", "method" to "GET", "path" to "/x", "req_id" to "r", "ms" to 1, "error" to "offline")
        AppLog.log(LogEvent.STORAGE_BUNDLE_FAILED, "save failed", "op" to "save", "error" to "io")
        assertEquals(listOf(LogLevel.WARNING, LogLevel.ERROR), sink.records.map { it.level })
    }

    @Test
    fun facade_recordsCarryTheContext_reqIdInsideARequest() = runTest {
        val sink = MemorySink()
        AppLog.sink = sink
        AppLog.minLevel = LogLevel.TRACE
        LogContext.screen = "map"
        LogContext.anonId = "9f2c41d07a3b5e68"
        LogContext.eventId = { 7 }
        try {
            withContext(LogContext.request("00112233445566aa")) {
                AppLog.info(LogEvent.NET_REACHABILITY, "in", "net" to "wifi")
                yield()
                AppLog.info(LogEvent.NET_REACHABILITY, "still in", "net" to "wifi")
            }
            AppLog.info(LogEvent.NET_REACHABILITY, "out", "net" to "wifi")
            assertEquals(listOf("00112233445566aa", "00112233445566aa", null), sink.records.map { it.context.reqId })
            val c = sink.records.first().context
            assertEquals("android", c.source)
            assertEquals("map", c.screen)
            assertEquals(7, c.eventId)
            assertEquals("9f2c41d07a3b5e68", c.anonId)
            assertEquals(LogContext.sessionId, c.sessionId)
            assertTrue(Regex("^[0-9a-f]{16}$").matches(LogContext.sessionId))
        } finally {
            LogContext.screen = null
            LogContext.anonId = null
            LogContext.eventId = { null }
        }
    }

    @Test
    fun facade_reportsMissingRequiredFields() {
        val sink = MemorySink()
        AppLog.sink = sink
        AppLog.minLevel = LogLevel.TRACE
        val problems = mutableListOf<Pair<LogEvent, List<String>>>()
        AppLog.onMissingFields = { event, missing -> problems += event to missing }
        AppLog.notice(LogEvent.LIFECYCLE_EVENT_JOINED, "joined", "via" to "code")
        AppLog.notice(LogEvent.LIFECYCLE_EVENT_JOINED, "joined", "event_id" to 5)
        assertEquals(listOf(LogEvent.LIFECYCLE_EVENT_JOINED to listOf("event_id")), problems)
        assertEquals("still logged (the server flags it)", 2, sink.records.size)
    }

    @Test
    fun envAndAnonId() {
        assertEquals("prod", LogContext.env("release", "attnd.app"))
        assertEquals("dev", LogContext.env("release", "dev.attnd.app"))
        assertEquals("dev", LogContext.env("dev", "attnd.app"))
        assertEquals("dev", LogContext.env("debug", "attnd.app"))
        val nov = YearMonth.of(2026, 11)
        val first = AnonId.resolve(null, nov, Random(1))
        assertTrue(Regex("^[0-9a-f]{16}$").matches(first.id))
        assertEquals("kept within the month", first, AnonId.resolve(first, nov, Random(2)))
        val dec = AnonId.resolve(first, YearMonth.of(2026, 12), Random(3))
        assertNotEquals("a new one each month", first.id, dec.id)
        assertEquals("2026-12", dec.month)
        assertNotEquals("a damaged one is replaced", "nothex", AnonId.resolve(AnonId.Stored("nothex", "2026-11"), nov).id)
        // The month is UTC's, as iOS AnonymousID (the same instants as LogCatalogueTests).
        assertEquals(nov, AnonId.month(Instant.ofEpochSecond(1_795_000_000)))
        assertEquals(nov, AnonId.month(Instant.ofEpochSecond(1_796_083_199)))
        assertEquals("evening of Nov 30 in Chicago is December", YearMonth.of(2026, 12), AnonId.month(Instant.ofEpochSecond(1_796_099_400)))
    }

    @Test
    fun facade_caught_recordsDomainTypeCodeAndTheErrorObject() {
        val sink = MemorySink()
        AppLog.sink = sink
        AppLog.minLevel = LogLevel.DEBUG
        AppLog.caught(com.arcu.attnd.data.net.ApiException(503), LogCategory.NET, "join")
        val r = sink.records.single()
        assertEquals(LogEvent.ERROR_CAUGHT.key, r.event)
        assertEquals("error by default", LogLevel.ERROR, r.level)
        assertEquals("logged in the caller's category", LogCategory.NET, r.cat)
        assertEquals(JsonPrimitive("join"), r.fields["where"])
        assertEquals(JsonPrimitive("ApiException"), r.fields["domain"])
        assertEquals(JsonPrimitive("http"), r.fields["type"])
        assertEquals(JsonPrimitive(503), r.fields["code"])
        val e = r.error!!
        assertEquals("ApiException", e.type)
        assertEquals(503, e.code)
        assertEquals("join", e.where)
        assertTrue(e.stack.isNotEmpty() && e.stack.size <= 40)
        AppLog.caught(java.io.IOException("offline"), LogCategory.NET, "refresh", LogLevel.WARNING)
        assertEquals(LogLevel.WARNING, sink.records.last().level)
    }

    @Test
    fun errorKind_classifiesNetworkFailures() {
        assertEquals("timeout", AppLog.errorKind(java.net.SocketTimeoutException()))
        assertEquals("dns", AppLog.errorKind(java.net.UnknownHostException("attnd.app")))
        assertEquals("offline", AppLog.errorKind(java.net.ConnectException()))
        assertEquals("tls", AppLog.errorKind(javax.net.ssl.SSLHandshakeException("x")))
        assertEquals("decode", AppLog.errorKind(java.io.IOException("Malformed response: x")))
        assertEquals("timeout", AppLog.errorKind(java.io.IOException("wrapped", java.net.SocketTimeoutException())))
        assertEquals("other", AppLog.errorKind(IllegalStateException()))
    }

    @Test
    fun requestFailed_offlineAndCancelledAreBelowWarning_asOnIos() {
        assertEquals(LogLevel.DEBUG, AppLog.requestFailedLevel("cancelled"))
        assertEquals(LogLevel.NOTICE, AppLog.requestFailedLevel("offline"))
        for (kind in listOf("timeout", "dns", "tls", "decode", "other")) assertEquals(kind, LogLevel.WARNING, AppLog.requestFailedLevel(kind))
        // No network: a host that can't be resolved is offline; with a network it stays dns.
        assertEquals("offline", AppLog.requestErrorKind(java.net.UnknownHostException("attnd.app"), "none"))
        assertEquals("dns", AppLog.requestErrorKind(java.net.UnknownHostException("attnd.app"), "wifi"))
        assertEquals("offline", AppLog.requestErrorKind(java.net.ConnectException(), "cell"))
    }

    @Test
    fun requestFailed_offline_isLoggedAtNotice_andStartsNoErrorUpload() = runTest {
        val sink = MemorySink()
        AppLog.sink = sink
        AppLog.minLevel = LogLevel.TRACE
        val net = LogContext.net
        LogContext.net = "none"
        val offline = object : com.arcu.attnd.data.net.HttpClient {
            override suspend fun execute(method: String, url: String, headers: Map<String, String>, body: String?): com.arcu.attnd.data.net.HttpResponse =
                throw java.net.UnknownHostException("example.test")
        }
        val tokens = object : com.arcu.attnd.data.api.AuthTokenProvider {
            override suspend fun token() = "t"
            override suspend fun reauthenticate(): String? = null
        }
        try {
            com.arcu.attnd.data.api.AttndApi(tokens, "https://example.test/api/v2/", offline).lookup("x")
        } catch (e: java.net.UnknownHostException) {
            // Not logged: the failure is what this test checks.
        } finally {
            LogContext.net = net
        }
        val failed = sink.records.single { it.event == LogEvent.NET_REQUEST_FAILED.key }
        assertEquals(LogLevel.NOTICE, failed.level)
        assertEquals(JsonPrimitive("offline"), failed.fields["error"])
        assertFalse(com.arcu.attnd.domain.ErrorBatcher.triggers(failed))
    }

    @Test
    fun facade_withoutSink_doesNothing() {
        AppLog.sink = null
        AppLog.minLevel = LogLevel.TRACE
        assertFalse(AppLog.isLoggable(LogLevel.FAULT))
        AppLog.fault(LogEvent.ERROR_ASSERTION, "no sink: no crash", "where" to "test")
    }

    // ── Viewer filter ────────────────────────────────────────────────────────

    @Test
    fun filter_levelCategoryTextAndErrorsOnly_newestFirst() {
        val records = listOf(
            record(seq = 1),
            record(seq = 2, level = LogLevel.ERROR, cat = LogCategory.LIVE, event = LogEvent.LIVE_START.key, msg = "Live Update not posted", fields = LogJson.fields(mapOf("posted" to false))),
            record(seq = 3, level = LogLevel.WARNING, cat = LogCategory.PUSH, event = LogEvent.PUSH_RECEIVED.key, msg = "Push content_updated", fields = LogJson.fields(mapOf("type" to "content_updated"))),
        )
        assertEquals(listOf(3L, 2L, 1L), LogFilter().apply(records).map { it.seq })
        assertEquals(listOf(2L), LogFilter(errorsOnly = true).apply(records).map { it.seq })
        assertEquals(listOf(3L, 2L), LogFilter(minLevel = LogLevel.WARNING).apply(records).map { it.seq })
        assertEquals(listOf(3L), LogFilter(categories = setOf(LogCategory.PUSH)).apply(records).map { it.seq })
        assertEquals(listOf(2L), LogFilter(text = "not POSTED").apply(records).map { it.seq })
        assertEquals("matches field values", listOf(1L), LogFilter(text = "304").apply(records).map { it.seq })
        assertEquals("and event names", listOf(3L), LogFilter(text = "push.rec").apply(records).map { it.seq })
    }

    // ── Debug mode ───────────────────────────────────────────────────────────

    @Test
    fun debugCode_isDPlusFiveCrockfordCharacters() {
        val random = Random(7)
        repeat(200) {
            val code = DebugMode.newCode(random)
            assertTrue(code, DebugMode.isValidCode(code))
            assertTrue(code, code.drop(2).none { it in "ILOU" })
        }
        assertFalse(DebugMode.isValidCode("D-7K3QI"))
        assertFalse(DebugMode.isValidCode("D-7K3Q"))
        assertFalse(DebugMode.isValidCode("X-7K3QX"))
        assertNotEquals(DebugMode.newCode(Random(1)), DebugMode.newCode(Random(2)))
    }

    @Test
    fun debugSession_tenMinutes_noPreRollAndCountdown() {
        val start = 1_000_000_000L
        val session = DebugSession.start("D-7K3QX", start)
        assertTrue(session.isActive(start))
        assertTrue(session.isActive(start + 9 * 60_000))
        assertFalse(session.isActive(start + 10 * 60_000))
        assertEquals(start, session.uploadFromMs) // nothing from before it was turned on
        assertEquals("10:00", session.remainingText(start))
        assertEquals("9:41", session.remainingText(start + 19_000))
        assertEquals("0:01", session.remainingText(start + 599_500))
        assertEquals("0:00", session.remainingText(start + 700_000))
    }

    @Test
    fun debugSession_storedAndRestored() {
        val session = DebugSession.start("D-7K3QX", 1_000L)
        assertEquals(session, DebugSession.decode(session.encode()))
        assertNull(DebugSession.decode(null))
        assertNull(DebugSession.decode("D-7K3QX|5|1"))
        assertNull(DebugSession.decode("nope|1|2"))
        assertEquals(0L, DebugSession.permanent("D-7K3QX").uploadFromMs)
    }

    @Test
    fun levels_devAndDebugSessionsAreDebug_productionErrorsOnDiskAndDebugCrumbsInMemory() {
        val session = DebugSession.start("D-7K3QX", 1_000L)
        assertEquals(LogLevel.DEBUG, DebugMode.level(dev = true, session = null, nowMs = 0))
        assertEquals("production keeps errors on disk", LogLevel.ERROR, DebugMode.level(dev = false, session = null, nowMs = 0))
        assertEquals(LogLevel.DEBUG, DebugMode.level(dev = false, session = session, nowMs = 2_000))
        assertEquals(LogLevel.ERROR, DebugMode.level(dev = false, session = session, nowMs = 1_000 + DebugMode.DURATION_MS))
        // As iOS LogPolicy: production captures debug+ in memory as breadcrumbs; nothing extra otherwise.
        assertEquals(LogLevel.DEBUG, DebugMode.captureLevel(LogLevel.ERROR, breadcrumbs = true))
        assertEquals(LogLevel.ERROR, DebugMode.captureLevel(LogLevel.ERROR, breadcrumbs = false))
        assertEquals(LogLevel.DEBUG, DebugMode.captureLevel(LogLevel.DEBUG, breadcrumbs = true))
        AppLog.setLevels(LogLevel.ERROR, breadcrumbs = true)
        assertEquals(LogLevel.ERROR, AppLog.diskLevel)
        assertEquals(LogLevel.DEBUG, AppLog.minLevel)
        AppLog.setLevels(DebugMode.RELEASE_LEVEL, breadcrumbs = false)
        assertTrue(DebugMode.uploads(dev = true, session = null, nowMs = 0))
        assertFalse(DebugMode.uploads(dev = false, session = null, nowMs = 0))
        assertEquals("dev", DebugMode.reason(true))
        assertEquals("debug_mode", DebugMode.reason(false))
    }
}
