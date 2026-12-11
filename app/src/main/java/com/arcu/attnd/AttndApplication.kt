package com.arcu.attnd

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.Trace
import android.util.Log
import com.arcu.attnd.data.AttestedTokenProvider
import com.arcu.attnd.data.BlockStoreDeviceId
import com.arcu.attnd.data.EventRepository
import com.arcu.attnd.data.HeadingSource
import com.arcu.attnd.data.HeartStore
import com.arcu.attnd.data.ImageDiskCache
import com.arcu.attnd.data.ImageLoader
import com.arcu.attnd.data.OnDeviceAssistant
import com.arcu.attnd.data.PermissionsState
import com.arcu.attnd.data.PlanStore
import com.arcu.attnd.data.ScheduleController
import com.arcu.attnd.data.ScheduleStore
import com.arcu.attnd.data.UsageReporter
import com.arcu.attnd.data.UserLocationSource
import com.arcu.attnd.data.WalkRouter
import com.arcu.attnd.data.api.AttndApi
import com.arcu.attnd.data.log.AndroidLogSink
import com.arcu.attnd.data.log.DiagnosticsController
import com.arcu.attnd.data.log.ExitReporter
import com.arcu.attnd.data.log.LaunchTiming
import com.arcu.attnd.data.log.LogStore
import com.arcu.attnd.data.log.MainThreadWatchdog
import com.arcu.attnd.data.log.PerfRecorder
import com.arcu.attnd.data.net.ServerHost
import com.arcu.attnd.data.prefs.DevicePrefs
import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.DebugMode
import com.arcu.attnd.domain.DeviceIdentity
import com.arcu.attnd.domain.DiagnosticsSource
import com.arcu.attnd.domain.InAppBanner
import com.arcu.attnd.domain.JoinLinks
import com.arcu.attnd.domain.LogContext
import com.arcu.attnd.domain.LogEvent
import com.arcu.attnd.domain.LogLevel
import com.arcu.attnd.domain.ServerSwitch
import com.arcu.attnd.domain.TestServer
import com.arcu.attnd.live.LiveNotifications
import com.arcu.attnd.live.LiveUpdateController
import com.arcu.attnd.push.PushNotifications
import com.arcu.attnd.util.integrity.AttestationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

class AttndApplication : Application() {

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        LaunchTiming.onProcessStart(Process.getStartUptimeMillis())
        val prefs = DevicePrefs(this)
        // Before anything builds a URL: the test server picked in Options (dev and debug builds), else the build's.
        ServerHost.install(ServerSwitch.resolve(BuildConfig.ATTND_SERVER, prefs.serverChoice, BuildConfig.DEV))
        // A debug build without a static key (the customer journey's): the key the journey wrote into the device file.
        if (BuildConfig.DEBUG && BuildConfig.ATTND_API_KEY.isEmpty()) {
            AttestedTokenProvider.debugKey = prefs.journeyApiKey.orEmpty()
        }
        // Logging first (spec §2), so everything after it can log: logcat + the ring buffer.
        LogContext.process = LogContext.Process(
            env = LogContext.env(BuildConfig.BUILD_TYPE, ServerHost.host),
            app = BuildConfig.VERSION_NAME,
            build = BuildConfig.VERSION_CODE.toString(),
            os = "Android ${Build.VERSION.RELEASE}",
            model = "${Build.MANUFACTURER} ${Build.MODEL}".take(48),
        )
        LogContext.eventId = { prefs.eventId }
        LogContext.anonId = prefs.anonId()
        val logStore = LogStore(File(filesDir, "logs"))
        val logSink = AndroidLogSink(this, logStore)
        // Breadcrumbs start once DiagnosticsController turns production error uploads on.
        AppLog.setLevels(if (BuildConfig.DEV) LogLevel.DEBUG else DebugMode.RELEASE_LEVEL, breadcrumbs = false)
        // Debug and dev builds: a record missing one of its event's required fields is flagged in logcat.
        if (BuildConfig.DEV) {
            AppLog.onMissingFields = { event, missing -> Log.w("Attnd/logging", "${event.key} is missing required fields $missing") }
        }
        AppLog.sink = logSink
        val blockStore = BlockStoreDeviceId(this)
        // Attestation must be ready before the first API call; warmup() fetches the JWT in the
        // background so it is usually cached by the time the UI needs data. Its device id waits
        // for resolveDeviceId (below) like every other reader (DevicePrefs.deviceId()). Outside the
        // trace section: lint's UnclosedTrace counts the suspending provider as code that may suspend.
        AttestationManager.init(this) { prefs.deviceId() }
        Trace.beginSection("app.onCreate")
        try {
            AttestationManager.warmup()
            PushNotifications.createChannel(this)
            LiveNotifications.createChannels(this)
            graph = AppGraph(this, prefs, logStore, logSink)
        } finally {
            Trace.endSection()
        }
        graph.exits.installCrashHandler(logSink)
        // perf.hang (iOS MainThreadWatchdog): debug and dev builds only.
        if (BuildConfig.DEV) MainThreadWatchdog { logSink.isForeground }.start()
        graph.exits.reportPendingLater()
        // Off the main thread: the device id, then (usual launch) give Block Store the id when it lacks it
        // (an install from before Block Store). Readers of the id wait for it (DevicePrefs.deviceId()).
        graph.appScope.launch(Dispatchers.IO) {
            resolveDeviceId(prefs, blockStore)
            syncDeviceIdToBlockStore(prefs, blockStore)
        }
    }

    /**
     * The first launch of an install (no id in the app's preferences): a reinstall on the same phone
     * takes its old id back from Block Store, waiting at most [BLOCK_STORE_TIMEOUT_MS] (only this
     * once), else a new UUID ([DeviceIdentity.resolve]). Later launches read the app's own copy straight
     * away. Runs in the background; attestation, join and every other request wait for it
     * ([DevicePrefs.deviceId]), so nothing reads an id before Block Store had its say.
     */
    private suspend fun resolveDeviceId(prefs: DevicePrefs, blockStore: BlockStoreDeviceId) {
        var resolved: String? = prefs.storedDeviceId
        try {
            if (resolved == null) {
                val kept = withTimeoutOrNull(BLOCK_STORE_TIMEOUT_MS) { blockStore.read() }
                val resolution = DeviceIdentity.resolve(prefs = null, blockStore = kept) { UUID.randomUUID().toString() }
                prefs.setDeviceId(resolution.id)
                resolved = resolution.id
            }
        } finally {
            // Never leave readers waiting, whatever happened above.
            prefs.deviceIdResolved(resolved ?: prefs.storedDeviceId ?: UUID.randomUUID().toString().also { prefs.setDeviceId(it) })
        }
    }

    private suspend fun syncDeviceIdToBlockStore(prefs: DevicePrefs, blockStore: BlockStoreDeviceId) {
        val id = prefs.storedDeviceId ?: return
        val resolution = DeviceIdentity.resolve(prefs = id, blockStore = blockStore.read()) { id }
        if (resolution.saveBlockStore) blockStore.write(resolution.id)
    }

    private companion object {
        const val BLOCK_STORE_TIMEOUT_MS = 2_000L
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Only the levels that mean memory is short (not just "UI hidden").
        if (level >= TRIM_MEMORY_BACKGROUND) {
            AppLog.warning(LogEvent.LIFECYCLE_MEMORY_WARNING, "Memory is low (trim level $level)", mapOf("level" to level))
        }
    }
}

/** Process-wide singletons (manual DI). */
class AppGraph(context: Context, val prefs: DevicePrefs, logStore: LogStore, val logSink: AndroidLogSink) {
    private val appContext = context.applicationContext

    /** For work that must outlive a screen, e.g. a refresh triggered by a push. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val api = AttndApi(AttestedTokenProvider)

    /** API-005: anonymous usage counts, flushed in the background on [appScope]. */
    val usage = UsageReporter(appScope, sender = { eventId, request -> api.sendUsage(eventId, request) })

    /** API-014: anonymous performance counts, sent with the usage batch of the joined event. */
    val perf = PerfRecorder(usage, eventId = { prefs.eventId })

    private val diagnosticsSource = DiagnosticsSource(
        app = BuildConfig.VERSION_NAME,
        build = BuildConfig.VERSION_CODE.toString(),
        os = "Android ${Build.VERSION.RELEASE}",
        model = "${Build.MANUFACTURER} ${Build.MODEL}".take(48),
    )

    /** API-013: debug mode, levels, log uploads (dev builds / debug sessions only) and the log viewer's data. */
    val diagnostics = DiagnosticsController(
        appContext, BuildConfig.DEV, BuildConfig.UPLOAD_LOGS, logStore, logSink, appScope, diagnosticsSource,
        send = { api.uploadDiagnostics("diagnostics/logs/", it) },
        anonId = { prefs.anonId() },
    )

    /** Crash / ANR / low-memory exits, reported anonymously at the next launch. */
    val exits = ExitReporter(
        appContext, appScope, diagnosticsSource,
        send = { api.uploadDiagnostics("diagnostics/reports/", it) },
        diag = { diagnostics.diagCode },
    )

    /**
     * API-007: the event's images in `filesDir/images/` (not the cache dir, which the OS may purge
     * mid-event). Read by [ImageLoader]; prefetched and cleared by [repository].
     */
    private val images = ImageDiskCache(File(appContext.filesDir, "images"), appScope).also {
        ImageLoader.diskCache = it
    }

    val repository = EventRepository(
        api = api,
        prefs = prefs,
        cacheFile = File(appContext.filesDir, "event_bundle.json"),
        appVersion = BuildConfig.VERSION_NAME,
        pushTokenProvider = { PushNotifications.currentToken(appContext) },
        usage = usage,
        images = images,
    )

    /** My schedule per event, on the device: the only stored list (migrated once from hearts and an older build's plan). */
    val scheduleStore = ScheduleStore.of(prefs)

    /** Hearted schedule items and locations, per event: My schedule's mirror (UI and the Live Update). */
    val hearts = HeartStore(scheduleStore)

    /** The user's position and the compass heading, only while a screen showing distances / arrows is visible. */
    val userLocation = UserLocationSource(appContext)
    val heading = HeadingSource(appContext, userLocation)

    /** Walking routes for the map card (Routes API with the Maps key, estimate fallback). */
    val walkRouter = WalkRouter(appContext, BuildConfig.MAPS_API_KEY)

    /** "Ask about this event" and the planner: Gemini Nano on the device (ML Kit GenAI Prompt API), created lazily. */
    val assistant = OnDeviceAssistant()

    /** The assistant's conversation, "Follow on Lock Screen", skipped items, urgent block and reminders, per event (on the device). */
    val plans = PlanStore(prefs, java.io.File(appContext.filesDir, "assistant"))

    /** My schedule: adds, removes, times, reminders (API-009 counts), shared by the UI, the assistant and the planner. */
    val schedule = ScheduleController(
        store = scheduleStore,
        bundle = { repository.bundle.value },
        track = { eventId, name, detail -> usage.track(eventId, name, detail) },
    )

    /** What the system allows the app (notifications, location), read on demand. */
    val permissions = PermissionsState(appContext, prefs)

    /** Organizer updates pushed while the app is open: the shell's in-app banner (iOS `InAppBannerOverlay`). */
    val inAppBanners = MutableSharedFlow<InAppBanner>(extraBufferCapacity = 4)

    /** The device-driven Live Update and reminders (shared spec §8). */
    val liveUpdates = LiveUpdateController(appContext, repository, hearts, plans, schedule, appScope, perf)

    /**
     * Attended customer-journey runs (attnd-web docs/system/journey.md → Attended runs): only dev and debug builds
     * talking to a test server, never production, post the owner's phone's marks (`device.…`) to the run.
     */
    private val journeyAllowed: Boolean
        get() = (BuildConfig.DEBUG || BuildConfig.DEV) && ServerHost.host != TestServer.PRODUCTION.host

    /** A join from [link]: with an attend token (`?journey=`) this phone reports to that run from now on. */
    fun journeyJoined(link: String, eventId: Int?) {
        if (!journeyAllowed) return
        val token = JoinLinks.journeyToken(link) ?: return
        prefs.journeyAttendToken = token
        journeyMark("device.joined", mapOf("event" to eventId?.toString().orEmpty()))
    }

    /** One mark to the attended run this phone joined from; nothing outside one. Failures are logged, not retried. */
    fun journeyMark(step: String, detail: Map<String, String> = emptyMap()) {
        if (!journeyAllowed) return
        val token = prefs.journeyAttendToken ?: return
        appScope.launch {
            val status = api.postJourneyMark(token, step, detail + ("platform" to "android"))
            AppLog.info(
                LogEvent.LIFECYCLE_JOURNEY_MARK, "Attended journey: $step $status",
                mapOf("step" to step, "status" to if (status == 200) "sent" else "failed", "http" to status),
            )
        }
    }

    init {
        api.diagSession = { diagnostics.diagCode }
        api.callListener = { call -> perf.onApiCall(call, logSink.isOffline) }
        // Leaves made offline in an earlier run (also retried after every successful refresh).
        appScope.launch { repository.sendPendingLeaves() }
        // Performance counts recorded outside an event go to the next one (API-014).
        appScope.launch {
            repository.bundle.map { it?.event?.id }.distinctUntilChanged().collect { perf.onEvent(it) }
        }
        // A new bundle gives My schedule's entries their fingerprints (organizer changes).
        appScope.launch { repository.bundle.collect { bundle -> bundle?.let(schedule::onBundle) } }
        // The Live Update follows the bundle (joins, refreshes, content_updated pushes), My schedule and its settings.
        appScope.launch {
            combine(repository.bundle, hearts.version, plans.version) { bundle, _, _ -> bundle?.contentVersion to bundle?.event?.id }
                .collect { liveUpdates.refresh() }
        }
    }
}
