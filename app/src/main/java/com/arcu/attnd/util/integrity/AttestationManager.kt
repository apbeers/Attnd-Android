package com.arcu.attnd.util.integrity

import android.content.Context
import androidx.core.content.edit
import com.arcu.attnd.data.attest.AndroidAttestRequest
import com.arcu.attnd.data.attest.AttestationApi
import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.LogEvent
import com.arcu.attnd.domain.RetryBackoff
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.Base64

/**
 * Manages the Google Play Integrity attestation flow and the resulting JWT lifecycle.
 *
 * Flow
 * ----
 * 1. Fetch a one-time nonce from GET /api/v1/attest/nonce/
 * 2. Request a Play Integrity token from IntegrityManager using that nonce
 * 3. POST {device_id, token, nonce} to POST /api/v1/attest/android/
 * 4. Store the returned JWT in SharedPreferences and return it
 *
 * Subsequent calls return the cached JWT until it expires or is invalidated.
 * If Play Integrity is unavailable (emulator, no Play Services), returns null
 * and AttestedTokenProvider falls back to the static ATTND_API_KEY. After a failure, Play Integrity
 * is not asked again for [RetryBackoff.attestRetryMs] (10 min, doubling, at most 1 h): requests in
 * between, and the 401s they get, return null at once. Only a successful attestation resets the
 * backoff (a 401 never does), so a phone that can't attest never hammers Google's daily quota or
 * the server. The failure count and time are kept in the preferences, so a restart doesn't reset them.
 *
 * Thread safety: a Mutex ensures only one attestation flow runs at a time even
 * when multiple coroutines call getToken() concurrently.
 */
object AttestationManager {

    private const val PREFS_NAME = "attnd_attestation"
    private const val KEY_JWT = "jwt"
    private const val KEY_FAILURES = "failures"
    private const val KEY_LAST_FAILURE_AT = "last_failure_at"

    // Expires 60 s early to handle clock skew and propagation lag
    private const val EXPIRY_BUFFER_SECONDS = 60L

    private var appContext: Context? = null
    private var deviceIdProvider: suspend () -> String = { "" }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mutex = Mutex()
    private val attestApi = AttestationApi()

    /** Failed attestations since the last success, and when the last one failed (restored by [init]). */
    @Volatile
    private var failures = 0

    @Volatile
    private var lastFailureAt = 0L

    // MARK: - Public API

    /** Call once from Application.onCreate(), before any API request. */
    fun init(context: Context, deviceId: suspend () -> String) {
        appContext = context.applicationContext
        deviceIdProvider = deviceId
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        failures = prefs.getInt(KEY_FAILURES, 0)
        lastFailureAt = prefs.getLong(KEY_LAST_FAILURE_AT, 0L)
    }

    /**
     * Kick off attestation in the background at app start so the JWT is warm
     * before the first real API call needs it.
     */
    fun warmup() {
        scope.launch { val _ = runCatching { getToken() } }
    }

    /**
     * Returns a valid JWT, running attestation if the cache is empty or stale.
     * Returns null if Play Integrity is unavailable (emulator / no Play Services).
     * Callers that get null should fall back to the static API key.
     */
    suspend fun getToken(): String? {
        val ctx = appContext ?: return null

        // Fast path — cached, non-expired token
        cachedToken(ctx)?.let { return it }
        // Backing off after a failure: no lock, no nonce, no Play Integrity call.
        if (!RetryBackoff.mayAttest(failures, lastFailureAt, System.currentTimeMillis())) return null

        // Serialize concurrent callers so only one attestation runs
        return mutex.withLock {
            // Check again after acquiring lock — another coroutine may have attested
            cachedToken(ctx)?.let { return@withLock it }
            if (!RetryBackoff.mayAttest(failures, lastFailureAt, System.currentTimeMillis())) return@withLock null
            runCatching { attest(ctx) }
                .onSuccess { recordOutcome(ctx, failures = 0, at = 0L) }
                .onFailure {
                    if (it is CancellationException) throw it
                    recordOutcome(ctx, failures = failures + 1, at = System.currentTimeMillis())
                    val retryMs = RetryBackoff.attestRetryMs(failures)
                    AppLog.warning(
                        LogEvent.AUTH_ATTEST_FAILED, "Attestation failed; static key fallback, retried in ${retryMs / 60_000} min",
                        mapOf(
                            "kind" to "play_integrity", "error" to AppLog.errorKind(it), "domain" to it.javaClass.simpleName,
                            "retry_after_s" to retryMs / 1000,
                        ),
                    )
                }
                .getOrNull()
        }
    }

    /**
     * Clear the cached JWT (call after receiving a 401 to force re-attestation). Keeps the failure backoff: while it
     * runs, the next [getToken] returns null without asking Play Integrity.
     */
    fun invalidateToken() {
        AppLog.info(LogEvent.AUTH_TOKEN_EXPIRED, "Stored attestation token dropped", mapOf("reason" to "401"))
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit { remove(KEY_JWT) }
    }

    private fun recordOutcome(context: Context, failures: Int, at: Long) {
        this.failures = failures
        lastFailureAt = at
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putInt(KEY_FAILURES, failures).putLong(KEY_LAST_FAILURE_AT, at)
        }
    }

    // MARK: - Attestation flow

    private suspend fun attest(context: Context): String {
        val deviceId = deviceIdProvider()

        // 1. Fetch nonce
        val nonce = attestApi.nonce()
        val started = System.nanoTime()
        AppLog.info(LogEvent.AUTH_ATTEST_STARTED, "Attestation started", mapOf("kind" to "play_integrity"))

        // 2. Request Play Integrity token
        val integrityMgr = IntegrityManager(context)
        val tokenResult = integrityMgr.fetchIntegrityToken(nonce)
        val integrityToken = tokenResult.getOrElse {
            throw AttestationException("Play Integrity token unavailable: ${it.message}", it)
        }

        // 3. Send to backend
        val jwt = attestApi.attestAndroid(
            AndroidAttestRequest(
                deviceId = deviceId,
                token = integrityToken,
                nonce = nonce,
            )
        )
        AppLog.info(
            LogEvent.AUTH_ATTEST_FINISHED, "Attestation complete",
            mapOf("kind" to "play_integrity", "ms" to (System.nanoTime() - started) / 1_000_000, "ok" to true),
        )

        // 4. Persist
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_JWT, jwt)
        }
        return jwt
    }

    // MARK: - Helpers

    /** Returns stored JWT if present and not within EXPIRY_BUFFER_SECONDS of expiry. */
    private fun cachedToken(context: Context): String? {
        val jwt = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_JWT, null) ?: return null
        return if (isJwtValid(jwt)) jwt else null
    }

    /**
     * Decode the JWT payload (no signature verification — we trust our own backend)
     * and check whether the `exp` claim is still in the future.
     */
    private fun isJwtValid(jwt: String): Boolean {
        return try {
            val parts = jwt.split(".")
            if (parts.size != 3) return false
            val payload = parts[1]
                .replace('-', '+').replace('_', '/')
                .let { it + "=".repeat((4 - it.length % 4) % 4) }
            val json = JSONObject(String(Base64.getDecoder().decode(payload)))
            val exp = json.getLong("exp")
            System.currentTimeMillis() / 1000 < exp - EXPIRY_BUFFER_SECONDS
        } catch (_: Exception) {
            false // Not logged: an unreadable cached token counts as expired, so the app attests again (logged there).
        }
    }
}

class AttestationException(message: String, cause: Throwable? = null) : Exception(message, cause)
