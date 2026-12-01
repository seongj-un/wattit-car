package app.wattit.car.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryBackoffTest {

    @Test
    fun ceilingDoublesFrom30SecondsTo30Minutes() {
        val ceilings = mutableListOf<Long>()
        val backoff = RetryBackoff { ceiling -> ceilings += ceiling; ceiling }
        repeat(9) { backoff.nextDelayMs() }
        assertEquals(
            listOf(30_000L, 60_000, 120_000, 240_000, 480_000, 960_000, 1_800_000, 1_800_000, 1_800_000),
            ceilings,
        )
    }

    @Test
    fun waitIsBetweenZeroAndTheCeiling() {
        val backoff = RetryBackoff()
        repeat(200) {
            val ceiling = backoff.ceilingMs()
            val wait = backoff.nextDelayMs()
            assertTrue("$wait not in 0..$ceiling", wait in 0..ceiling)
        }
    }

    @Test
    fun pickerOutOfRangeIsClamped() {
        assertEquals(30_000L, RetryBackoff { Long.MAX_VALUE }.nextDelayMs())
        assertEquals(0L, RetryBackoff { -5 }.nextDelayMs())
    }

    @Test
    fun resetStartsAgainAt30Seconds() {
        val backoff = RetryBackoff { it }
        repeat(4) { backoff.nextDelayMs() }
        backoff.reset()
        assertEquals(30_000L, backoff.nextDelayMs())
    }
}
