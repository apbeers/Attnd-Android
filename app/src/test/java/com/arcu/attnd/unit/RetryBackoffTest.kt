package com.arcu.attnd.unit

import com.arcu.attnd.domain.RetryBackoff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The refresh retry poll (same constants as iOS) and the Play Integrity attestation backoff. */
class RetryBackoffTest {

    @Test
    fun refresh_doublesFromFifteenSecondsToFiveMinutes() {
        val expected = listOf(0L, 15_000L, 30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L)
        expected.forEachIndexed { failures, ms -> assertEquals("failures $failures", ms, RetryBackoff.refreshRetryMs(failures, 0.5)) }
        assertEquals(300_000L, RetryBackoff.refreshRetryMs(1_000, 0.5))
    }

    @Test
    fun refresh_jitterIsPlusMinusTwentyPercent() {
        assertEquals(12_000L, RetryBackoff.refreshRetryMs(1, 0.0))
        assertEquals(18_000L, RetryBackoff.refreshRetryMs(1, 1.0))
        assertEquals(240_000L, RetryBackoff.refreshRetryMs(20, 0.0))
        assertEquals(360_000L, RetryBackoff.refreshRetryMs(20, 1.0))
        // Out-of-range randoms are clamped.
        assertEquals(18_000L, RetryBackoff.refreshRetryMs(1, 7.0))
        assertEquals(12_000L, RetryBackoff.refreshRetryMs(1, -1.0))
        for (i in 0..100) {
            val ms = RetryBackoff.refreshRetryMs(3, i / 100.0)
            assertTrue("$ms", ms in 48_000L..72_000L)
        }
    }

    @Test
    fun attest_tenMinutesDoublingCappedAtAnHour() {
        assertEquals(0L, RetryBackoff.attestRetryMs(0))
        assertEquals(10 * 60_000L, RetryBackoff.attestRetryMs(1))
        assertEquals(20 * 60_000L, RetryBackoff.attestRetryMs(2))
        assertEquals(40 * 60_000L, RetryBackoff.attestRetryMs(3))
        assertEquals(60 * 60_000L, RetryBackoff.attestRetryMs(4))
        assertEquals(60 * 60_000L, RetryBackoff.attestRetryMs(500))
    }

    @Test
    fun attest_waitsOutTheBackoffAndOnlyASuccessResetsIt() {
        val failedAt = 1_000_000_000L
        assertTrue("no failure yet", RetryBackoff.mayAttest(failures = 0, lastFailureAt = 0L, now = failedAt))
        assertFalse(RetryBackoff.mayAttest(1, failedAt, failedAt))
        assertFalse(RetryBackoff.mayAttest(1, failedAt, failedAt + 10 * 60_000L - 1))
        assertTrue(RetryBackoff.mayAttest(1, failedAt, failedAt + 10 * 60_000L))
        assertFalse("second failure waits 20 min", RetryBackoff.mayAttest(2, failedAt, failedAt + 19 * 60_000L))
        assertTrue(RetryBackoff.mayAttest(2, failedAt, failedAt + 20 * 60_000L))
        assertFalse("capped at an hour", RetryBackoff.mayAttest(9, failedAt, failedAt + 59 * 60_000L))
        assertTrue(RetryBackoff.mayAttest(9, failedAt, failedAt + 60 * 60_000L))
        assertTrue("a clock set back is never stuck", RetryBackoff.mayAttest(3, failedAt, failedAt - 1))
    }
}
