package app.wattit.car.domain

import kotlin.random.Random

/**
 * Retry delays from the car app guide: the ceiling starts at 30 s and doubles after every failure up to
 * 30 min, and the actual wait is a random value between 0 and the ceiling (full jitter), so cars that lost
 * the server at the same moment do not come back together. [reset] after a success.
 */
class RetryBackoff(private val pick: (ceilingMs: Long) -> Long = { Random.nextLong(0, it + 1) }) {
    private var failures = 0

    fun ceilingMs(): Long {
        var ceiling = FIRST_MS
        repeat(failures) { ceiling = (ceiling * 2).coerceAtMost(MAX_MS) }
        return ceiling
    }

    /** The wait before the next try, counting one more failure. */
    fun nextDelayMs(): Long {
        val ceiling = ceilingMs()
        if (ceiling < MAX_MS) failures++
        return pick(ceiling).coerceIn(0, ceiling)
    }

    fun reset() {
        failures = 0
    }

    companion object {
        const val FIRST_MS = 30_000L
        const val MAX_MS = 30 * 60_000L
    }
}
