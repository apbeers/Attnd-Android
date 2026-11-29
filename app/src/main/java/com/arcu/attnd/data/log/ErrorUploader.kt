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
 * Production error uploads (API-032, docs/shared/logging.md §4): in release builds outside debug mode, every record at
 * warning or above goes to `POST diagnostics/logs/` with up to 50 records before it (`crumb: true`), `reason:
 * "error"`, the month's `anon_id` and the launch's `session_id`, no debug code. Uploads wait [debounceMs] so a
 * burst of errors is one upload, and at most 20 go per hour ([ErrorUploadBudget], stored). `429` / `503` wait
 * for `Retry-After`, a failure keeps the records for the next try (60 s), `400` / `413` drop them.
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
                delay(maxOf(wait, notBeforeMs - clock()))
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

    /** One upload of everything due; returns how long to wait before trying again, or null when done. */
    internal suspend fun uploadOnce(): Long? = mutex.withLock {
        if (!enabled) return null
        val now = clock()
        if (now < notBeforeMs) return notBeforeMs - now
        val (allowed, next) = budget.get().spend(now)
        if (!allowed) {
            notBeforeMs = next.nextAllowedMs(now)
            return notBeforeMs - now
        }
        val entries = synchronized(batcher) { batcher.take() }
        if (entries.isEmpty()) return null
        val lines = entries.map { (record, crumb) -> LogJson.encode(record, crumb) }
        val batch = LogUpload.batches(lines).firstOrNull().orEmpty()
        // A single upload; anything beyond the size limit (rare) waits for the next one.
        val rest = entries.drop(batch.size)
        if (rest.isNotEmpty()) synchronized(batcher) { batcher.putBack(rest) }
        val body = LogUploader.gzip(
            LogUpload.body("error", null, LogContext.anonId, LogContext.sessionId, LogContext.process.env, source, batch),
        )
        val response = try {
            send(body)
        } catch (e: CancellationException) {
            synchronized(batcher) { batcher.putBack(entries.take(batch.size)) }
            throw e
        } catch (e: Exception) {
            // Offline or similar: keep the records, try again in a minute (this line is a crumb, never a trigger).
            AppLog.warning(LogEvent.LOGGING_UPLOAD_FAILED, "Error upload failed (${AppLog.errorKind(e)})", "error" to AppLog.errorKind(e), "entries" to batch.size)
            synchronized(batcher) { batcher.putBack(entries.take(batch.size)) }
            notBeforeMs = clock() + LogUpload.BACKOFF_MS
            return LogUpload.BACKOFF_MS
        }
        // The server answered: that counts toward the hour.
        budget.set(next)
        when {
            response.isSuccessful || response.code == 400 || response.code == 413 -> {
                AppLog.debug(LogEvent.LOGGING_UPLOAD, "Error upload: ${batch.size} lines, ${response.code}", "entries" to batch.size, "bytes" to body.size, "status" to response.code)
                if (synchronized(batcher) { batcher.hasPending }) debounceMs else null
            }
            response.code == 429 || response.code == 503 -> {
                val wait = LogUpload.retryAfterMs(response.header("Retry-After"), Instant.ofEpochMilli(clock()))
                synchronized(batcher) { batcher.putBack(entries.take(batch.size)) }
                notBeforeMs = clock() + wait
                AppLog.debug(LogEvent.LOGGING_UPLOAD, "Error upload deferred ${wait / 1000} s", "entries" to batch.size, "bytes" to body.size, "status" to response.code, "retry_after_s" to wait / 1000)
                wait
            }
            else -> {
                AppLog.warning(LogEvent.LOGGING_UPLOAD_FAILED, "Error upload failed (${response.code})", "error" to "http", "status" to response.code, "entries" to batch.size)
                synchronized(batcher) { batcher.putBack(entries.take(batch.size)) }
                notBeforeMs = clock() + LogUpload.BACKOFF_MS
                LogUpload.BACKOFF_MS
            }
        }
    }

    companion object {
        /** A burst of errors within this becomes one upload. */
        const val DEBOUNCE_MS = 4_000L
    }
}
