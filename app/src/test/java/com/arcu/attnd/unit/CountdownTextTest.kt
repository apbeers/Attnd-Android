package com.arcu.attnd.unit

import com.arcu.attnd.domain.CountdownText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** Countdowns: attnd-web `docs/shared/screens.md` §5, iOS `CountdownTextTests` case for case. */
class CountdownTextTest {
    private fun check(seconds: Long, text: String?, spoken: String?) {
        assertEquals(text, CountdownText.format(seconds))
        assertEquals(spoken, CountdownText.accessibilityLabel(seconds))
    }

    @Test
    fun formatAndSpokenLabel() {
        check(0, null, null)
        check(-5, null, null)
        check(1, "0:01", "1 second")
        check(59, "0:59", "59 seconds")
        check(845, "14:05", "14 minutes 5 seconds")
        check(3_600, "1:00:00", "1 hour")
        check(8_045, "2:14:05", "2 hours 14 minutes 5 seconds")
        check(86_399, "23:59:59", "23 hours 59 minutes 59 seconds")
        check(86_400, "1d 0h 0m", "1 day")
        check(86_460, "1d 0h 1m", "1 day 1 minute")
        check(274_350, "3d 4h 12m", "3 days 4 hours 12 minutes")
        check(604_740, "6d 23h 59m", "6 days 23 hours 59 minutes")
        check(604_800, "7 days", "7 days")
        check(3_896_340, "45 days", "45 days")
        check(34_560_000, "400 days", "400 days")
    }

    private val now = Instant.parse("2027-01-15T08:00:00Z")

    @Test
    fun secondsRoundUp() {
        assertEquals(1, CountdownText.seconds(now, now.plusMillis(300)))
        assertEquals(10, CountdownText.seconds(now, now.plusSeconds(10)))
        assertEquals(0, CountdownText.seconds(now, now.minusMillis(500)))
    }

    @Test
    fun nextTick() {
        fun tick(leftMillis: Long): Long? = CountdownText.nextTick(now, now.plusMillis(leftMillis))?.let { Duration.between(now, it).toMillis() }
        assertEquals(500L, tick(8_045_500))
        assertEquals(31_000L, tick(274_350_000))
        assertEquals(8_341_000L, tick(3_896_340_000))
        assertEquals(1_000L, tick(86_400_000))
        assertNull(tick(0))
    }
}
