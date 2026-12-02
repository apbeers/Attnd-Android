package com.arcu.attnd.domain

import java.time.Duration
import java.time.Instant

/**
 * Countdown text (attnd-web `docs/shared/screens.md` §5, iOS `CountdownText`, the same cases in `CountdownTextTest`):
 * "14:05" / "2:14:05" under a day, "3d 4h 12m" up to 7 days, "45 days" after; the spoken label with the units
 * spelled out; and when the text next changes, so the views (`rememberCountdownSeconds`) redraw only then.
 */
object CountdownText {
    const val DAY = 86_400L
    const val WEEK = 7 * DAY

    /** The time left rounded up to whole seconds (≤ 0 once [target] is reached). */
    fun seconds(from: Instant, to: Instant): Long {
        val left = Duration.between(from, to)
        return if (left.nano > 0) left.seconds + 1 else left.seconds
    }

    /** "0:59", "14:05", "2:14:05" under a day; "3d 4h 12m" up to 7 days; "45 days" after; null at 0 or less. */
    fun format(seconds: Long): String? {
        if (seconds <= 0) return null
        val d = seconds / DAY
        val h = seconds % DAY / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return when {
            seconds >= WEEK -> "$d days"
            seconds >= DAY -> "${d}d ${h}h ${m}m"
            h > 0 -> "$h:${two(m)}:${two(s)}"
            else -> "$m:${two(s)}"
        }
    }

    /** The units spelled out, zeros left out: "45 days", "3 days 4 hours 12 minutes", "1 day"; null at 0 or less. */
    fun accessibilityLabel(seconds: Long): String? {
        if (seconds <= 0) return null
        val d = seconds / DAY
        val h = seconds % DAY / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        val units = when {
            seconds >= WEEK -> listOf(d to "day")
            seconds >= DAY -> listOf(d to "day", h to "hour", m to "minute")
            else -> listOf(h to "hour", m to "minute", s to "second")
        }
        return units.filter { it.first > 0 }.joinToString(" ") { (n, unit) -> "$n $unit${if (n == 1L) "" else "s"}" }
    }

    /** When the text next changes (each second under a day, each minute up to 7 days, each day after); null once reached. */
    fun nextTick(from: Instant, to: Instant): Instant? {
        val s = seconds(from, to)
        if (s <= 0) return null
        val next = when {
            s >= WEEK -> s / DAY * DAY - 1
            s >= DAY -> s / 60 * 60 - 1
            else -> s - 1
        }
        return to.minusSeconds(next)
    }

    private fun two(n: Long) = if (n < 10) "0$n" else "$n"
}
