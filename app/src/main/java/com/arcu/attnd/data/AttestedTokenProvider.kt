package com.arcu.attnd.data

import com.arcu.attnd.BuildConfig
import com.arcu.attnd.data.api.AuthTokenProvider
import com.arcu.attnd.util.integrity.AttestationManager

/**
 * Bearer token for the API: the Play Integrity attestation JWT when the device can attest,
 * otherwise the static `BuildConfig.ATTND_API_KEY` (debug builds, emulators, CI), or in a debug build without one
 * [debugKey].
 */
object AttestedTokenProvider : AuthTokenProvider {

    /**
     * Debug builds only (`AttndApplication`): the static key a debug build built without one reads from the device
     * file ([com.arcu.attnd.data.prefs.DevicePrefs.journeyApiKey]). attnd-web's customer journey builds its APK
     * keyless, so the APK and the Gradle caches it keeps between runs hold no key, and writes the key there before
     * each launch (scripts/journey/device.py).
     */
    @Volatile
    var debugKey: String = ""

    override suspend fun token(): String =
        AttestationManager.getToken() ?: BuildConfig.ATTND_API_KEY.ifEmpty { debugKey }

    /** After a 401: drop the cached JWT and re-attest. Null (no Play Integrity) means don't retry. */
    override suspend fun reauthenticate(): String? {
        AttestationManager.invalidateToken()
        return AttestationManager.getToken()
    }
}
