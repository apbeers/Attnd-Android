package com.arcu.attnd.data.log

import com.arcu.attnd.data.net.HttpResponse
import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.DiagnosticsSource
import com.arcu.attnd.domain.ErrorBatcher
import com.arcu.attnd.domain.ErrorUploadBudget
import com.arcu.attnd.domain.LogContext
import com.arcu.attnd.domain.LogEvent
import com.arcu.attnd.domain.LogJson
import com.arcu.attnd.domain.LogRecord
import com.arcu.attnd.domain.LogUpload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * Production error uploads (API-032, docs/shared/logging.md §4, as iOS `LogUploader.uploadErrors`): in release builds
 * outside debug mode, every record at warning or above goes to `POST diagnostics/logs/` with up to 50 records before it
 * (`crumb: true`), `reason: "error"`, the month's `anon_id` and the launch's `session_id`, no debug code. Uploads wait
 * [debounceMs] so a burst of errors goes together, then leave as uploads of at most 51 entries
 * ([ErrorBatcher.takeUpload]: each error with its crumbs, errors packed while they fit), one after the other. Each is
 * one of the 20 per hour ([ErrorUploadBudget], a sliding hour, stored), spent when it is sent; what the hour can't take
 * is dropped (`logging.dropped`, `reason: "rate"`). `429` / `503` set a not-before time from `Retry-After` and end the
 * burst, a failed upload ends it too (dropped: the error stays on disk in "Recent logs", and the budget keeps a crash
 * loop small); `400` / `413` drop that upload with a warning and the rest still go.
 * Fed by `AndroidLogSink.onRecords` on the log writer thread.
 */
class ErrorUploader(
    private val scope: CoroutineScope,
    private val source: DiagnosticsSource,
    private val budget: BudgetStore,
    private val send: suspend (gzipJson: ByteArray) -> HttpResponse,
    private val clock: () -> Long = System::currentTimeMillis,
    private val debounceMs: Long = DEBOUNCE_MS,
) {
    /** Where the hourly count is kept (the local diagnostics preferences in the app). */
    interface BudgetStore {
        fun get(): ErrorUploadBudget
        fun set(value: ErrorUploadBudget)
    }

    private val batcher = ErrorBatcher()
    private val mutex = Mutex()
    private var job: Job? = null

    @Volatile
    private var notBeforeMs = 0L

    /** Off in dev builds, local debug builds, debug mode (everything uploads then) and screenshot mode. */
    @Volatile
    var enabled: Boolean = false
        set(value) {
            field = value
            if (!value) synchronized(batcher) { batcher.take() }
        }

    /** Every written record, in order (log writer thread). */
    fun onRecords(records: List<LogRecord>) {
        if (!enabled) return
        var due = false
        synchronized(batcher) {
            records.forEach { if (batcher.add(it)) due = true }
        }
        if (due) schedule(debounceMs)
    }

    @Synchronized
    private fun schedule(waitMs: Long) {
        if (job?.isActive == true) return
        job = scope.launch {
            var wait = waitMs
            while (true) {
                delay(wait)
                wait = uploadOnce() ?: break
            }
            // Records that arrived while this upload ran (their schedule() saw it still active).
            val more = synchronized(this@ErrorUploader) {
                job = null
                enabled && synchronized(batcher) { batcher.hasPending }
            }
            if (more) schedule(debounceMs)
        }
    }

    /** One upload; returns 0 when another one is due right away, or null when the burst is done. */
    internal suspend fun uploadOnce(): Long? = mutex.withLock {
        if (!enabled) return null
        // One error (or a few) with its crumbs: at most 51 entries, what the server takes.
        val entries = synchronized(batcher) { batcher.takeUpload() }
        if (entries.isEmpty()) return null
        val now = clock()
        val (allowed, next) = budget.get().spend(now)
        if (now < notBeforeMs || !allowed) {
            // The hour's 20 are spent, or the server asked to wait: this burst is not sent.
            val left = entries.size + synchronized(batcher) { batcher.take().size }
            AppLog.debug(LogEvent.LOGGING_DROPPED, "Error upload skipped (hourly limit)", "count" to left, "reason" to "rate")
            return null
        }
        budget.set(next)
        val lines = entries.map { (record, crumb) -> LogJson.encode(record, crumb) }
        // Over the size limit (rare): the oldest crumbs go, so the upload still ends with its error.
        var skip = 0
        while (skip < lines.size - 1 && LogUpload.batches(lines.drop(skip)).firstOrNull().orEmpty().size < lines.size - skip) skip++
        val batch = LogUpload.batches(lines.drop(skip)).firstOrNull().orEmpty()
        if (batch.isEmpty()) return if (synchronized(batcher) { batcher.hasPending }) 0L else null
        val body = LogUploader.gzip(
            LogUpload.body("error", null, LogContext.anonId, LogContext.sessionId, LogContext.process.env, source, batch),
        )
        val response = try {
            send(body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline or similar: the burst ends here (the error stays on disk); this line is never a trigger.
            AppLog.warning(LogEvent.LOGGING_UPLOAD_FAILED, "Error upload failed (${AppLog.errorKind(e)}), dropped", "error" to AppLog.errorKind(e), "entries" to batch.size)
            endBurst()
            return null
        }
        when {
            response.isSuccessful -> {
                val crumbs = entries.drop(skip).count { it.second }
                AppLog.debug(LogEvent.LOGGING_BREADCRUMBS, "Sent ${batch.size - crumbs} error(s) with $crumbs lines before them", "count" to crumbs)
                if (synchronized(batcher) { batcher.hasPending }) 0L else null
            }
            response.code == 400 || response.code == 413 -> {
                // The server can't use this upload: dropped, said in the logging category (never a trigger itself).
                AppLog.warning(LogEvent.LOGGING_UPLOAD_FAILED, "Error upload rejected (${response.code}), dropped", "error" to "rejected", "status" to response.code, "entries" to batch.size)
                if (synchronized(batcher) { batcher.hasPending }) 0L else null
            }
            response.code == 429 || response.code == 503 -> {
                val wait = LogUpload.retryAfterMs(response.header("Retry-After"), Instant.ofEpochMilli(clock()))
                notBeforeMs = clock() + wait
                AppLog.debug(LogEvent.LOGGING_UPLOAD, "Error upload deferred ${wait / 1000} s, burst dropped", "entries" to batch.size, "bytes" to body.size, "status" to response.code, "retry_after_s" to wait / 1000)
                endBurst()
                null
            }
            else -> {
                AppLog.warning(LogEvent.LOGGING_UPLOAD_FAILED, "Error upload failed (${response.code}), dropped", "error" to "http", "status" to response.code, "entries" to batch.size)
                endBurst()
                null
            }
        }
    }

    /** The rest of the burst goes no further (a 429 or a failure). */
    private fun endBurst() {
        synchronized(batcher) { batcher.take() }
    }

    companion object {
        /** A burst of errors within this becomes one burst of uploads (iOS `LogCore.errorUploadDelay`). */
        const val DEBOUNCE_MS = 2_000L
    }
}
