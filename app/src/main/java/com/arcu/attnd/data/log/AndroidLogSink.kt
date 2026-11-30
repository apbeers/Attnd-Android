package com.arcu.attnd.data.log

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.LogCategory
import com.arcu.attnd.domain.LogContext
import com.arcu.attnd.domain.LogEvent
import com.arcu.attnd.domain.LogLevel
import com.arcu.attnd.domain.LogRecord
import com.arcu.attnd.domain.LogSink
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The app's [LogSink] (record v2): `android.util.Log` with the tag `Attnd/<cat>`, plus the ring buffer
 * ([LogStore]) written by one background thread, so callers never touch the disk. Only records at
 * [AppLog.diskLevel] and above go to logcat and the disk; the rest (production's breadcrumbs) only get their `seq`
 * and go to [onRecords]. Also keeps two parts of
 * [LogContext] current: foreground/background (started activities) and the network (`wifi` / `cell` / `none` /
 * `other`); and maps `Trace` sections.
 */
class AndroidLogSink(
    application: Application,
    private val store: LogStore,
) : LogSink {

    /** The debug code every record carries while a session runs ([LogContext.diag]). */
    var diag: String?
        get() = LogContext.diag
        set(value) {
            LogContext.diag = value
        }

    private var net: String
        get() = LogContext.net
        set(value) {
            LogContext.net = value
        }

    @Volatile
    private var startedActivities = 0
        set(value) {
            field = value
            LogContext.state = if (value > 0) "fg" else "bg"
        }

    /** How many records were just written, for the uploader's wake-up (it reads the store itself). */
    @Volatile
    var onWritten: ((Int) -> Unit)? = null

    /** The records just written, with their `seq`, in order (the production error uploads; writer thread). */
    @Volatile
    var onRecords: ((List<LogRecord>) -> Unit)? = null

    /** Records dropped because the writer fell behind (reported as `logging.dropped`). */
    private val dropped = java.util.concurrent.atomic.AtomicInteger(0)

    /** A record and whether it is kept on disk (decided when it was logged). */
    private class Queued(val record: LogRecord, val toDisk: Boolean)

    private val queue = LinkedBlockingQueue<Queued>(QUEUE_CAPACITY)
    private val writer = Thread({ writeLoop() }, "attnd-log-writer").apply {
        isDaemon = true
        priority = Thread.MIN_PRIORITY
    }

    val isForeground: Boolean get() = startedActivities > 0

    init {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        try {
            application.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        val now = when {
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "wifi"
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                            else -> "other"
                        }
                        if (now != net) {
                            net = now
                            AppLog.info(
                                LogEvent.NET_REACHABILITY, "Network: $now",
                                mapOf("net" to now, "expensive" to !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)),
                            )
                        }
                    }

                    override fun onLost(network: Network) {
                        net = "none"
                        AppLog.info(LogEvent.NET_REACHABILITY, "Network: none", mapOf("net" to "none"))
                    }
                }
            )
        } catch (e: RuntimeException) {
            // No network state (permission or service missing): records say "none".
            AppLog.caught(e, LogCategory.NET, "network_callback", LogLevel.WARNING)
        }
        writer.start()
    }

    /** Offline according to the system (for `perf_api_error` = offline). */
    val isOffline: Boolean get() = net == "none"

    override fun monoMs(): Long = SystemClock.elapsedRealtime()

    override fun write(record: LogRecord) {
        val toDisk = record.level >= AppLog.diskLevel
        if (toDisk) Log.println(priority(record.level), record.cat.tag, "${record.event} ${record.msg}")
        // Never block the caller: when the writer falls far behind, newer records are dropped.
        if (!queue.offer(Queued(record, toDisk))) dropped.incrementAndGet()
    }

    /** Writes everything queued now, on the calling thread (the crash handler, before the process dies). */
    fun flushBlocking() {
        val pending = ArrayList<Queued>()
        queue.drainTo(pending)
        store.append(pending.map { it.record }, pending.map { it.toDisk })
    }

    private fun writeLoop() {
        val batch = ArrayList<Queued>(64)
        while (true) {
            try {
                val first = queue.poll(30, TimeUnit.SECONDS) ?: continue
                batch += first
                queue.drainTo(batch, 499)
                val sequenced = store.append(batch.map { it.record }, batch.map { it.toDisk })
                val written = batch.count { it.toDisk }
                batch.clear()
                onWritten?.invoke(written)
                onRecords?.invoke(sequenced)
                val lost = dropped.getAndSet(0)
                if (lost > 0) {
                    AppLog.warning(LogEvent.LOGGING_DROPPED, "$lost log records dropped", mapOf("count" to lost, "reason" to "rate"))
                }
            } catch (_: InterruptedException) {
                return // Not logged: the process is shutting the writer down.
            } catch (_: Exception) {
                // Not logged: the writer thread can't log its own failure (it would queue into itself).
                batch.clear()
            }
        }
    }

    // A pass-through: AppLog.section pairs begin and end in a try/finally.
    @SuppressLint("UnclosedTrace")
    override fun beginSection(name: String) = Trace.beginSection(name.take(MAX_SECTION))

    override fun endSection() = Trace.endSection()

    override fun beginAsyncSection(name: String, cookie: Int) = Trace.beginAsyncSection(name.take(MAX_SECTION), cookie)

    override fun endAsyncSection(name: String, cookie: Int) = Trace.endAsyncSection(name.take(MAX_SECTION), cookie)

    private fun priority(level: LogLevel): Int = when (level) {
        LogLevel.TRACE -> Log.VERBOSE
        LogLevel.DEBUG -> Log.DEBUG
        LogLevel.INFO, LogLevel.NOTICE -> Log.INFO
        LogLevel.WARNING -> Log.WARN
        LogLevel.ERROR -> Log.ERROR
        LogLevel.FAULT -> Log.ASSERT
    }

    companion object {
        private const val QUEUE_CAPACITY = 5_000
        private const val MAX_SECTION = 127

        /** The installed sink, if [AppLog] has one of this type. */
        val installed: AndroidLogSink? get() = AppLog.sink as? AndroidLogSink
    }
}
