package com.arcu.attnd.unit

import com.arcu.attnd.data.UsageReporter
import com.arcu.attnd.data.api.ApiCall
import com.arcu.attnd.data.log.ErrorUploader
import com.arcu.attnd.data.log.LogStore
import com.arcu.attnd.data.log.LogUploader
import com.arcu.attnd.data.log.PerfRecorder
import com.arcu.attnd.data.net.HttpResponse
import com.arcu.attnd.domain.DebugSession
import com.arcu.attnd.domain.DiagnosticsSource
import com.arcu.attnd.domain.ExitKind
import com.arcu.attnd.domain.ExitReport
import com.arcu.attnd.domain.ExitReports
import com.arcu.attnd.domain.LogCategory
import com.arcu.attnd.domain.ErrorBatcher
import com.arcu.attnd.domain.ErrorUploadBudget
import com.arcu.attnd.domain.LogContext
import com.arcu.attnd.domain.LogJson
import com.arcu.attnd.domain.LogLevel
import com.arcu.attnd.domain.LogRecord
import com.arcu.attnd.domain.LogUpload
import com.arcu.attnd.domain.PerfMetric
import com.arcu.attnd.domain.RecordContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.time.Instant
import java.util.zip.GZIPInputStream

/** API-013/014: the ring buffer, log upload batches and cursors, exit reports and the performance buckets. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsUploadTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val source = DiagnosticsSource("2.0.131", "131000", "Android 16", "Google Pixel 9")
    private val base = Instant.parse("2026-11-15T19:00:00Z").toEpochMilli()

    private fun record(
        atMs: Long,
        diag: String? = "D-7K3QX",
        msg: String = "line",
        level: LogLevel = LogLevel.DEBUG,
        cat: LogCategory = LogCategory.NET,
        seq: Long = 0,
    ) = LogRecord(
        ts = LogJson.timestamp(Instant.ofEpochMilli(atMs)), monoMs = 0, seq = seq, level = level,
        cat = cat, event = "net.request.finished", msg = msg, context = RecordContext(diag = diag),
    )

    // ── Ring buffer ──────────────────────────────────────────────────────────

    @Test
    fun store_assignsSeqInOrder_andContinuesAfterRestart() {
        val dir = folder.newFolder("logs")
        val store = LogStore(dir)
        store.append(listOf(record(base), record(base + 1)))
        assertEquals(listOf(1L, 2L), store.records().map { it.seq })
        val reopened = LogStore(dir)
        reopened.append(listOf(record(base + 2)))
        assertEquals(listOf(1L, 2L, 3L), reopened.records().map { it.seq })
    }

    @Test
    fun store_sequencesBreadcrumbs_butKeepsOnlyWhatGoesToDisk() {
        val store = LogStore(folder.newFolder("logs"))
        // Production: an info crumb gets its seq (it may go with an error) but stays in memory.
        val out = store.append(listOf(record(base, level = LogLevel.INFO), record(base + 1, level = LogLevel.ERROR)), listOf(false, true))
        assertEquals(listOf(1L, 2L), out.map { it.seq })
        assertEquals(listOf(2L), store.records().map { it.seq })
        assertEquals(listOf(3L), store.append(listOf(record(base + 2)), listOf(false)).map { it.seq })
        assertEquals(listOf(2L), store.records().map { it.seq })
    }

    @Test
    fun store_keepsTheNewestWithinItsBudget() {
        val dir = folder.newFolder("logs")
        val store = LogStore(dir, maxBytes = 20_000)
        repeat(400) { store.append(listOf(record(base + it, msg = "x".repeat(60)))) }
        val records = store.records()
        assertEquals("newest kept", 400L, records.last().seq)
        assertTrue("older ones dropped", records.first().seq > 1)
        assertTrue(dir.listFiles()!!.sumOf { it.length() } <= 20_000 + 1_000)
        assertEquals(records.map { it.seq }, records.map { it.seq }.sorted())
        store.clear()
        assertTrue(store.lines().isEmpty())
    }

    // ── Batches and Retry-After ──────────────────────────────────────────────

    @Test
    fun batches_byCountAndSize() {
        val lines = (1..1_200).map { "{\"n\":$it}" }
        val batches = LogUpload.batches(lines)
        assertEquals(listOf(500, 500, 200), batches.map { it.size })
        assertEquals(lines, batches.flatten())
        val sized = LogUpload.batches(listOf("a".repeat(40), "b".repeat(40), "c".repeat(40)), maxBytes = 100)
        assertEquals(listOf(2, 1), sized.map { it.size })
        assertEquals("an oversized line is dropped", listOf(listOf("ok")), LogUpload.batches(listOf("x".repeat(200), "ok"), maxBytes = 100))
    }

    @Test
    fun body_isTheV2Shape() {
        val lines = listOf(LogJson.encode(record(base)))
        val body = Json.parseToJsonElement(
            LogUpload.body("debug_mode", "D-7K3QX", "9f2c41d07a3b5e68", "1b7e00000000aaaa", "prod", source, lines),
        ).jsonObject
        assertEquals(2, body["v"]!!.jsonPrimitive.content.toInt())
        assertEquals("android", body["source"]!!.jsonPrimitive.content)
        assertEquals("prod", body["env"]!!.jsonPrimitive.content)
        assertEquals("D-7K3QX", body["session"]!!.jsonPrimitive.content)
        assertEquals("debug_mode", body["reason"]!!.jsonPrimitive.content)
        assertEquals("9f2c41d07a3b5e68", body["anon_id"]!!.jsonPrimitive.content)
        assertEquals("1b7e00000000aaaa", body["session_id"]!!.jsonPrimitive.content)
        assertEquals("2.0.131", body["app"]!!.jsonPrimitive.content)
        assertEquals(1, body["entries"]!!.jsonArray.size)
        assertEquals("net.request.finished", body["entries"]!!.jsonArray[0].jsonObject["event"]!!.jsonPrimitive.content)
        assertEquals(2, body["entries"]!!.jsonArray[0].jsonObject["v"]!!.jsonPrimitive.content.toInt())

        val error = Json.parseToJsonElement(LogUpload.body("error", null, "9f2c41d07a3b5e68", "1b7e00000000aaaa", "prod", source, lines)).jsonObject
        assertEquals("error", error["reason"]!!.jsonPrimitive.content)
        assertFalse("error uploads carry no debug code", "session" in error)
    }

    // ── Production error uploads ─────────────────────────────────────────────

    @Test
    fun viewerTitle_logsInDevBuilds_recentLogsInProductionEvenInDebugMode() {
        assertEquals("Logs", com.arcu.attnd.data.log.DiagnosticsState(dev = true).viewerTitle)
        assertEquals("Recent logs", com.arcu.attnd.data.log.DiagnosticsState(dev = false).viewerTitle)
        assertEquals("Recent logs", com.arcu.attnd.data.log.DiagnosticsState(dev = false, session = DebugSession.start("D-7K3QX", base)).viewerTitle)
    }

    @Test
    fun errorBatcher_sendsTheErrorWithUpToFiftyCrumbs_eachRecordOnce() {
        val batcher = ErrorBatcher()
        (1L..60L).forEach { assertFalse(batcher.add(record(base + it, level = LogLevel.INFO, seq = it))) }
        assertFalse("nothing due before a warning", batcher.hasPending)
        assertTrue(batcher.add(record(base + 61, level = LogLevel.WARNING, seq = 61)))
        val first = batcher.take()
        assertEquals((11L..61L).toList(), first.map { it.first.seq })
        assertEquals(List(50) { true } + false, first.map { it.second })
        assertFalse(batcher.hasPending)

        // After the error: the next records wait as the next error's crumbs (never sent twice).
        batcher.add(record(base + 62, level = LogLevel.INFO, seq = 62))
        assertTrue(batcher.add(record(base + 63, level = LogLevel.ERROR, seq = 63)))
        assertTrue(batcher.add(record(base + 64, level = LogLevel.FAULT, seq = 64)))
        assertEquals(listOf(62L to true, 63L to false, 64L to false), batcher.take().map { it.first.seq to it.second })
    }

    @Test
    fun errorBatcher_ignoresTheLoggingSystemsOwnWarnings_andIsBounded() {
        val batcher = ErrorBatcher(crumbs = 3, maxPending = 10)
        assertFalse("an upload failing must not upload", batcher.add(record(base, level = LogLevel.WARNING, cat = LogCategory.LOGGING)))
        repeat(10) { batcher.add(record(base + it, level = LogLevel.WARNING, seq = it.toLong() + 1)) }
        val taken = batcher.take()
        assertEquals("the logging line went as a crumb, then 10 warnings, bounded to 10", 10, taken.size)
        assertEquals("the newest are kept", listOf(1L, 10L), listOf(taken.first().first.seq, taken.last().first.seq))
        // Trace is never a breadcrumb.
        batcher.add(record(base, level = LogLevel.TRACE, seq = 20))
        batcher.add(record(base, level = LogLevel.ERROR, seq = 21))
        assertEquals(listOf(21L), batcher.take().map { it.first.seq })
        assertEquals("as iOS ErrorReportBuffer.maxPending", 300, ErrorBatcher.MAX_PENDING)
    }

    @Test
    fun errorBatcher_busyBurst_splitsIntoUploadsTheServerTakes() {
        val batcher = ErrorBatcher()
        var seq = 0L
        // Six errors, each after 50 lines: 306 lines kept (300), never one upload over 51 (the server's
        // ERROR_UPLOAD_MAX). The same case as iOS testErrorUploads_BusyBurstSplitsIntoUploadsTheServerTakes.
        repeat(6) {
            repeat(50) { batcher.add(record(base + ++seq, level = LogLevel.INFO, seq = seq)) }
            assertTrue(batcher.add(record(base + ++seq, level = LogLevel.ERROR, seq = seq)))
        }
        assertEquals(51, ErrorBatcher.MAX_UPLOAD_ENTRIES)
        val uploads = generateSequence { batcher.takeUpload().takeIf { it.isNotEmpty() } }.toList()
        assertEquals(6, uploads.size)
        uploads.forEach { upload ->
            assertTrue(upload.size <= 51)
            assertEquals("each upload ends with its error", listOf(false), upload.takeLast(1).map { it.second })
            assertTrue(upload.dropLast(1).all { it.second })
        }
        assertEquals(51, uploads.last().size)
        assertEquals("the oldest 6 lines were cut from the burst", 45, uploads.first().size)
        assertEquals((7L..306L).toList(), uploads.flatten().map { it.first.seq })
        assertFalse(batcher.hasPending)
    }

    @Test
    fun errorBatcher_smallErrorsShareAnUpload_oversizedKeepsTheNewestCrumbs() {
        val batcher = ErrorBatcher()
        var seq = 0L
        repeat(3) {
            repeat(20) { batcher.add(record(base + ++seq, level = LogLevel.INFO, seq = seq)) }
            batcher.add(record(base + ++seq, level = LogLevel.WARNING, seq = seq))
        }
        assertEquals(listOf(42, 21), generateSequence { batcher.takeUpload().takeIf { it.isNotEmpty() } }.map { it.size }.toList())

        // More crumbs than fit (iOS testErrorUploads_OversizedGroupKeepsTheNewestCrumbs): the newest 50 go with the error.
        val wide = ErrorBatcher(crumbs = 60)
        (1L..60L).forEach { wide.add(record(base + it, seq = it)) }
        wide.add(record(base + 61, level = LogLevel.ERROR, seq = 61))
        val upload = wide.takeUpload()
        assertEquals(51, upload.size)
        assertEquals(11L, upload.first().first.seq)
        assertFalse(wide.hasPending)
    }

    @Test
    fun errorUploader_busyBurst_isSeveralUploads_eachCountsTowardTheHour() = runTest {
        LogContext.anonId = "9f2c41d07a3b5e68"
        val sizes = mutableListOf<Int>()
        val budget = MemoryBudget()
        val uploader = ErrorUploader(TestScope(testScheduler), source, budget, send = { gz ->
            sizes += Json.parseToJsonElement(gunzip(gz)).jsonObject["entries"]!!.jsonArray.size
            HttpResponse(if (sizes.size == 2) 413 else 200, null, emptyMap())
        }, clock = { base })
        uploader.enabled = true
        var seq = 0L
        val burst = (1..3).flatMap {
            List(50) { record(base, diag = null, level = LogLevel.INFO, seq = ++seq) } + record(base, diag = null, level = LogLevel.ERROR, seq = ++seq)
        }
        uploader.onRecords(burst)
        testScheduler.advanceUntilIdle()
        assertEquals("a 413 drops only its own upload", listOf(51, 51, 51), sizes)
        assertEquals(3, budget.value.count)
        LogContext.anonId = null
    }

    @Test
    fun errorBudget_twentyInASlidingHour_storedAcrossRestarts() {
        // iOS testErrorUploadBudget_TwentyAnHour: one a minute for 20 minutes, none at 30, one again past the hour.
        val start = 1_800_000_000_000L
        var budget = ErrorUploadBudget()
        repeat(20) { minute ->
            val (ok, next) = budget.spend(start + minute * 60_000L)
            assertTrue(ok)
            budget = next
        }
        val (ok, after) = ErrorUploadBudget.decode(budget.encode()).spend(start + 30 * 60_000L)
        assertFalse("the 21st in the hour is not sent", ok)
        val (again, last) = after.spend(start + ErrorUploadBudget.HOUR_MS + 1_000)
        assertTrue("the first send left the hour", again)
        assertEquals(20, last.count)
        assertEquals(ErrorUploadBudget(), ErrorUploadBudget.decode("garbage"))
        assertEquals("an older build's start|count reads as an empty hour", ErrorUploadBudget(), ErrorUploadBudget.decode("1800000000000|5"))
    }

    private class MemoryBudget : ErrorUploader.BudgetStore {
        var value = ErrorUploadBudget()
        override fun get() = value
        override fun set(value: ErrorUploadBudget) {
            this.value = value
        }
    }

    @Test
    fun errorUploader_oneUploadForABurst_reasonError_anonymous() = runTest {
        LogContext.anonId = "9f2c41d07a3b5e68"
        val sent = mutableListOf<String>()
        val uploader = ErrorUploader(TestScope(testScheduler), source, MemoryBudget(), send = { gz ->
            sent += gunzip(gz)
            HttpResponse(200, """{"accepted":3}""", emptyMap())
        }, clock = { base })
        uploader.enabled = true
        uploader.onRecords(listOf(record(base, diag = null, level = LogLevel.INFO, seq = 1), record(base + 1, diag = null, level = LogLevel.ERROR, seq = 2)))
        uploader.onRecords(listOf(record(base + 2, diag = null, level = LogLevel.WARNING, seq = 3)))
        testScheduler.advanceUntilIdle()

        val body = Json.parseToJsonElement(sent.single()).jsonObject
        assertEquals("error", body["reason"]!!.jsonPrimitive.content)
        assertEquals("9f2c41d07a3b5e68", body["anon_id"]!!.jsonPrimitive.content)
        assertEquals(LogContext.sessionId, body["session_id"]!!.jsonPrimitive.content)
        assertFalse("session" in body)
        val entries = body["entries"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("1", "2", "3"), entries.map { it["seq"]!!.jsonPrimitive.content })
        assertEquals("true", entries[0]["crumb"]!!.jsonPrimitive.content)
        assertFalse("crumb" in entries[1])
        assertFalse("no device id in an error upload", body.toString().contains("device"))
        LogContext.anonId = null
    }

    @Test
    fun errorUploader_offOutsideProduction_andDropsAFailedBurst_asIos() = runTest {
        var fail = true
        val sent = mutableListOf<String>()
        val budget = MemoryBudget()
        val uploader = ErrorUploader(TestScope(testScheduler), source, budget, send = { gz ->
            if (fail) throw java.net.ConnectException("offline")
            sent += gunzip(gz)
            HttpResponse(200, null, emptyMap())
        }, clock = { base })
        uploader.onRecords(listOf(record(base, level = LogLevel.ERROR, seq = 1)))
        assertNull("disabled (dev build, debug mode): nothing due", uploader.uploadOnce())

        uploader.enabled = true
        uploader.onRecords(listOf(record(base, level = LogLevel.ERROR, seq = 2)))
        uploader.onRecords(listOf(record(base, level = LogLevel.ERROR, seq = 3)))
        assertNull("a failure ends the burst", uploader.uploadOnce())
        assertEquals("spent when sent", 1, budget.value.count)
        fail = false
        assertNull("nothing kept for a retry (the error stays on disk)", uploader.uploadOnce())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun errorUploader_whatTheHourCantTakeIsDropped_andA429EndsTheBurst() = runTest {
        val sent = mutableListOf<String>()
        val budget = MemoryBudget()
        var status = 200
        val uploader = ErrorUploader(TestScope(testScheduler), source, budget, send = { gz ->
            sent += gunzip(gz)
            HttpResponse(status, null, if (status == 429) mapOf("Retry-After" to listOf("120")) else emptyMap())
        }, clock = { base })
        uploader.enabled = true
        budget.value = ErrorUploadBudget(List(20) { base - 60_000L })
        uploader.onRecords(listOf(record(base, level = LogLevel.ERROR, seq = 1)))
        assertNull("over the hour's 20: dropped", uploader.uploadOnce())
        assertNull(uploader.uploadOnce())
        assertTrue(sent.isEmpty())

        budget.value = ErrorUploadBudget()
        status = 429
        uploader.onRecords(listOf(record(base, level = LogLevel.ERROR, seq = 2)))
        assertNull(uploader.uploadOnce())
        assertEquals(1, sent.size)
        status = 200
        uploader.onRecords(listOf(record(base, level = LogLevel.ERROR, seq = 3)))
        assertNull("still within Retry-After: dropped", uploader.uploadOnce())
        assertEquals(1, sent.size)
        assertEquals(2_000L, ErrorUploader.DEBOUNCE_MS)
    }

    // ── Uploader ─────────────────────────────────────────────────────────────

    private class MemoryCursors : LogUploader.Cursors {
        val map = mutableMapOf<String, Long>()
        override fun get(code: String) = map[code] ?: 0L
        override fun set(code: String, seq: Long) {
            map[code] = seq
        }
    }

    private fun gunzip(bytes: ByteArray) = GZIPInputStream(ByteArrayInputStream(bytes)).readBytes().toString(Charsets.UTF_8)

    @Test
    fun uploader_sendsOnlyTheSession_noPreRoll_onceEach() = runTest {
        val store = LogStore(folder.newFolder("logs"))
        val start = base + 10 * 60_000
        store.append(
            listOf(
                record(start - 6 * 60_000, diag = null, msg = "too old"),
                record(start - 4 * 60_000, diag = null, msg = "before the session"),
                record(start - 60_000, diag = "D-OTHER", msg = "another session"),
                record(start + 1_000, msg = "in session"),
            )
        )
        val sent = mutableListOf<String>()
        val cursors = MemoryCursors()
        val uploader = LogUploader(store, TestScope(testScheduler), source, cursors, send = { gz ->
            sent += gunzip(gz)
            HttpResponse(200, """{"accepted":1}""", emptyMap())
        }, clock = { start + 2_000 })
        uploader.start(DebugSession("D-7K3QX", start, start + 600_000), "debug_mode")

        assertEquals(LogUpload.INTERVAL_MS, uploader.uploadOnce())
        val entries = Json.parseToJsonElement(sent.single()).jsonObject["entries"]!!.jsonArray
        assertEquals(listOf("in session"), entries.map { it.jsonObject["msg"]!!.jsonPrimitive.content })
        assertEquals(4L, cursors.get("D-7K3QX"))

        uploader.uploadOnce()
        assertEquals("nothing new: nothing sent", 1, sent.size)
        uploader.stop()
    }

    @Test
    fun uploader_honoursRetryAfter_andKeepsTheCursor() = runTest {
        val store = LogStore(folder.newFolder("logs"))
        store.append(listOf(record(base + 1_000)))
        var now = base + 2_000
        var calls = 0
        val cursors = MemoryCursors()
        val uploader = LogUploader(store, TestScope(testScheduler), source, cursors, send = {
            calls++
            HttpResponse(429, null, mapOf("Retry-After" to listOf("90")))
        }, clock = { now })
        uploader.start(DebugSession("D-7K3QX", base, base + 600_000), "debug_mode")

        assertEquals(90_000L, uploader.uploadOnce())
        assertEquals(0L, cursors.get("D-7K3QX"))
        now += 30_000
        assertEquals("still waiting: no request", 60_000L, uploader.uploadOnce())
        assertEquals(1, calls)
        uploader.stop()
    }

    @Test
    fun uploader_withoutSession_sendsNothing() = runTest {
        val store = LogStore(folder.newFolder("logs"))
        store.append(listOf(record(base)))
        var calls = 0
        val uploader = LogUploader(store, TestScope(testScheduler), source, MemoryCursors(), send = {
            calls++
            HttpResponse(200, null, emptyMap())
        })
        uploader.uploadOnce()
        assertEquals(0, calls)
    }

    // ── Exit reports ─────────────────────────────────────────────────────────

    private val anrTrace = "----- pid 123 at 2026-11-15 -----\n\"main\" prio=5 tid=1 Blocked\n  at com.arcu.attnd.a.b(SourceFile:12)"
    private val crashStack = "java.lang.IllegalStateException: boom for a@b.cc\n\tat com.arcu.attnd.a.b(SourceFile:12)"

    @Test
    fun exitReports_newSinceAndShape() {
        val crash = ExitReport(ExitKind.CRASH, base + 2, "crash", null, true, 120_000, 180_000, ExitReports.trimStack(crashStack), "java.lang.IllegalStateException", "boom for a@b.cc")
        val anr = ExitReport(ExitKind.ANR, base + 1, "anr", "Input dispatching timed out", true, null, null, ExitReports.trimStack(anrTrace))
        val old = ExitReport(ExitKind.LOW_MEMORY, base - 1, "low_memory", null, false, null, null, null)
        assertEquals(listOf(anr, crash), ExitReports.newSince(listOf(crash, old, anr), base))

        val body = Json.parseToJsonElement(ExitReports.body(source, listOf(anr, crash))).jsonObject
        assertEquals("android", body["platform"]!!.jsonPrimitive.content)
        val reports = body["reports"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("anr", "crash"), reports.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals("java.lang.IllegalStateException: boom for [email]", reports[1]["summary"]!!.jsonPrimitive.content)
        assertEquals("java.lang.IllegalStateException", reports[1]["exception"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(reports[1]["stack"]!!.jsonPrimitive.content.contains("[email]"))
        assertEquals("Input dispatching timed out", reports[0]["summary"]!!.jsonPrimitive.content)
        assertTrue(reports[0]["occurred_at"]!!.jsonPrimitive.content.endsWith("Z"))
        assertFalse("no device id anywhere", body.toString().contains("device"))
    }

    @Test
    fun exitReports_exceptionFromTheFirstLine_andTrim() {
        assertEquals("java.lang.IllegalStateException" to "boom for a@b.cc", ExitReports.exception(crashStack))
        assertEquals("kotlin.KotlinNullPointerException" to null, ExitReports.exception("kotlin.KotlinNullPointerException\n\tat x"))
        assertNull(ExitReports.exception(anrTrace))
        assertNull(ExitReports.exception(null))
        assertNull(ExitReports.trimStack("  "))
        assertTrue(ExitReports.trimStack("x\n".repeat(100_000))!!.endsWith("(truncated)"))
    }

    // ── Performance counts ───────────────────────────────────────────────────

    @Test
    fun perfBuckets_matchApiV2Exactly() {
        // API-014 edges: 249/250/499/500 ms, 0.5 s, 4 s, 60 s; `<X` = less than X.
        assertEquals("<0.5s", PerfMetric.launchBucket(499))
        assertEquals("<1s", PerfMetric.launchBucket(500))
        assertEquals("<4s", PerfMetric.launchBucket(3_999))
        assertEquals(">=4s", PerfMetric.launchBucket(4_000))
        assertEquals("<250ms", PerfMetric.fetchBucket(249))
        assertEquals("<500ms", PerfMetric.fetchBucket(250))
        assertEquals("<500ms", PerfMetric.fetchBucket(499))
        assertEquals("<1s", PerfMetric.fetchBucket(500))
        assertEquals("<5s", PerfMetric.fetchBucket(4_999))
        assertEquals(">=5s", PerfMetric.fetchBucket(5_000))
        assertEquals("<5s", PerfMetric.pushDelayBucket(4_999))
        assertEquals("<10s", PerfMetric.pushDelayBucket(9_000))
        assertEquals("<15s", PerfMetric.pushDelayBucket(10_000))
        assertEquals("<60s", PerfMetric.pushDelayBucket(59_999))
        assertEquals(">=60s", PerfMetric.pushDelayBucket(60_000))
        assertEquals("<100ms", PerfMetric.plannerBucket(99))
        assertEquals("<2s", PerfMetric.plannerBucket(1_999))
        assertEquals(">=2s", PerfMetric.plannerBucket(2_000))
        assertEquals("<250ms", PerfMetric.mapBucket(249))
        assertEquals("<500ms", PerfMetric.mapBucket(250))
        assertEquals("<2s", PerfMetric.mapBucket(1_500))
        assertEquals(">=4s", PerfMetric.mapBucket(4_000))
        assertNull(PerfMetric.apiErrorDetail(304))
        assertEquals("4xx", PerfMetric.apiErrorDetail(429))
        assertEquals("5xx", PerfMetric.apiErrorDetail(503))
        assertEquals("timeout", PerfMetric.apiErrorDetail(null, timeout = true))
        assertEquals("offline", PerfMetric.apiErrorDetail(null))
        assertNull(PerfMetric.apiErrorDetail(304))
    }

    @Test
    fun perfRecorder_bundleTimingsAndErrors_pendingUntilAnEvent() = runTest {
        val sent = mutableListOf<Pair<Int, List<String>>>()
        val usage = UsageReporter(TestScope(testScheduler), sender = { id, request ->
            sent += id to request.events.map { "${it.name}:${it.detail}:${it.count}" }
        })
        var eventId: Int? = null
        val perf = PerfRecorder(usage, eventId = { eventId })

        perf.record(PerfMetric.LAUNCH_COLD, "<1s") // no event yet: waits
        eventId = 5
        perf.onApiCall(ApiCall("GET", "events/{id}/bundle/", 304, 120, 0), offline = false)
        perf.onApiCall(ApiCall("GET", "events/{id}/bundle/", 200, 700, 9_000), offline = false)
        perf.onApiCall(ApiCall("POST", "events/{id}/join/", 503, 30, 0), offline = false)
        perf.onApiCall(ApiCall("GET", "events/lookup/", 404, 30, 0), offline = false)
        perf.onApiCall(ApiCall("POST", "events/{id}/usage/", 500, 30, 0), offline = false)
        perf.onApiCall(ApiCall("POST", "diagnostics/logs/", 429, 30, 0), offline = false)
        perf.onApiCall(ApiCall("GET", "events/{id}/bundle/", null, 15_000, 0, timedOut = true), offline = false)
        // The first 401 (re-attest and retry) isn't counted, as iOS; a 401 on the retry is.
        perf.onApiCall(ApiCall("POST", "events/{id}/join/", 401, 30, 0, attempt = 1), offline = false)
        perf.onApiCall(ApiCall("POST", "events/{id}/join/", 401, 30, 0, attempt = 2), offline = false)
        perf.onEvent(5)
        usage.flush()

        val names = sent.flatMap { it.second }.toSet()
        assertEquals(
            setOf(
                "perf_bundle_304:<250ms:1", "perf_bundle_fetch:<1s:1", "perf_api_error:5xx:2", "perf_api_error:4xx:2",
                "perf_api_error:timeout:1", "perf_launch_cold:<1s:1",
            ),
            names,
        )
        assertTrue(sent.all { it.first == 5 })

        perf.suspended = true
        perf.record(PerfMetric.MAP_FIRST_RENDER, "<1s")
        usage.flush()
        assertFalse(sent.flatMap { it.second }.any { it.startsWith("perf_map") })
    }
}
