package io.github.joroizin.callrecorder.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallLogWindowTest {

    private val minute = 60_000L

    @Test
    fun `an incoming call is found from when it started to ring`() {
        val answered = 10 * minute
        val window = callLogWindow(anchor = answered, endedAt = answered + minute, notBefore = 0)
        assertTrue(answered - 80_000 in window)
        assertTrue(answered + minute + 1_000 in window)
        assertFalse(answered - 2 * minute in window)
    }

    @Test
    fun `the call before is not in the window`() {
        // A Wi-Fi call, then 78 seconds after it began a call that has no call log entry. The
        // Wi-Fi call's entry used to be taken for the second call.
        val firstCall = 10 * minute
        val firstCallEnded = firstCall + 50_000
        val secondCall = firstCall + 78_000
        val window = callLogWindow(anchor = secondCall, endedAt = secondCall + minute, notBefore = firstCallEnded)
        assertFalse(firstCall in window)
        assertTrue(secondCall in window)
    }

    @Test
    fun `a phone that has been quiet for long changes nothing`() {
        val call = 100 * minute
        assertEquals(
            callLogWindow(anchor = call, endedAt = call + minute, notBefore = 0),
            callLogWindow(anchor = call, endedAt = call + minute, notBefore = call - 30 * minute),
        )
    }

    @Test
    fun `a second call that rings during the first is still found`() {
        // The phone was not free of calls between the two, so the limit is from before the first.
        val quietUntil = 10 * minute
        val secondRang = quietUntil + 40_000
        val secondAnswered = secondRang + 20_000
        val window = callLogWindow(anchor = secondAnswered, endedAt = secondAnswered + minute, notBefore = quietUntil)
        assertTrue(secondRang in window)
    }
}
