package com.arcu.attnd.domain

/**
 * How long to wait before trying again after failures in a row: the bundle refresh's retry poll (the same constants
 * as iOS) and Play Integrity attestation. Exponential, doubling from a first delay up to a cap; only a success resets
 * the count. Pure Kotlin, unit tested (`RetryBackoffTest`).
 */
object RetryBackoff {

    /** Refresh: the retry poll after the first failed refresh. */
    const val REFRESH_FIRST_MS = 15_000L

    /** Refresh: the longest retry poll (thousands of phones at an opening must not keep a struggling server down). */
    const val REFRESH_MAX_MS = 5 * 60_000L

    /** Refresh: ±20 % random jitter, so phones that failed together don't retry together. */
    const val REFRESH_JITTER = 0.2

    /** Attestation: no new Play Integrity request for this long after the first failure. */
    const val ATTEST_FIRST_MS = 10 * 60_000L

    /** Attestation: the longest wait between Play Integrity requests while they keep failing. */
    const val ATTEST_MAX_MS = 60 * 60_000L

    /** [first] × 2^(failures − 1), capped at [max]; 0 for no failures. */
    fun exponentialMs(failures: Int, first: Long, max: Long): Long {
        if (failures <= 0) return 0L
        // 2^30 × 15 s is far past any cap; stop doubling before Long overflows.
        val doublings = (failures - 1).coerceAtMost(30)
        return (first shl doublings).coerceAtMost(max)
    }

    /**
     * The wait before the next refresh after [failures] failed refreshes in a row: 15 s, 30 s, 60 s, 120 s, 240 s,
     * then 5 min, each ±20 %. [unit] is a uniform random number in [0, 1] (0.5 = no jitter).
     */
    fun refreshRetryMs(failures: Int, unit: Double): Long {
        val base = exponentialMs(failures, REFRESH_FIRST_MS, REFRESH_MAX_MS)
        val factor = 1.0 + (unit.coerceIn(0.0, 1.0) * 2 - 1) * REFRESH_JITTER
        return Math.round(base * factor)
    }

    /** The wait after [failures] failed attestations in a row: 10 min, 20 min, 40 min, then 1 h. */
    fun attestRetryMs(failures: Int): Long = exponentialMs(failures, ATTEST_FIRST_MS, ATTEST_MAX_MS)

    /**
     * Whether attestation may ask Play Integrity now: no failure since the last success, or [attestRetryMs] has passed
     * since the last failure at [lastFailureAt]. A clock set back before the failure allows it (never stuck).
     */
    fun mayAttest(failures: Int, lastFailureAt: Long, now: Long): Boolean =
        failures <= 0 || now - lastFailureAt !in 0 until attestRetryMs(failures)
}
