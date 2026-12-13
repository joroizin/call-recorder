package io.github.joroizin.callrecorder.service

import io.github.joroizin.callrecorder.data.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppCallDetailsTest {

    private val second = 1_000L

    private fun call(name: String, from: Long?, until: Long?) =
        AppCall("com.whatsapp", Direction.INCOMING, "+15550100", name, from, until)

    @Test
    fun `a recording gets the call it was made of`() {
        // Answered at 10 s, recording from 11 s, call over at 40 s, recording stopped just after.
        val calls = listOf(call("Dana", 10 * second, 40 * second))
        assertEquals("Dana", appCallFor(calls, 11 * second, 40 * second + 700)?.name)
    }

    @Test
    fun `a call still in progress counts up to the end of the recording`() {
        // The recording was stopped by hand in the middle of the call.
        val calls = listOf(call("Dana", 10 * second, null))
        assertEquals("Dana", appCallFor(calls, 11 * second, 20 * second)?.name)
    }

    @Test
    fun `a call that only rang is nobody's recording`() {
        // A video meeting is being recorded; a WhatsApp call rings and is not answered.
        val calls = listOf(call("Dana", null, 30 * second))
        assertNull(appCallFor(calls, 0, 60 * second))
    }

    @Test
    fun `an earlier call is not taken for this recording`() {
        val calls = listOf(call("Dana", 0, 30 * second))
        assertNull(appCallFor(calls, 45 * second, 90 * second))
    }

    @Test
    fun `a short call inside a long recording does not name it`() {
        // A one-minute call answered in the middle of a half-hour meeting.
        val calls = listOf(call("Dana", 600 * second, 660 * second))
        assertNull(appCallFor(calls, 0, 1800 * second))
    }

    @Test
    fun `of two calls the one that fills more of the recording wins`() {
        val calls = listOf(call("Dana", 0, 10 * second), call("Noa", 10 * second, 60 * second))
        assertEquals("Noa", appCallFor(calls, 2 * second, 60 * second)?.name)
    }

    @Test
    fun `without any call there is nothing to attach`() {
        assertNull(appCallFor(emptyList(), 0, 60 * second))
    }

    @Test
    fun `a call starts when it is placed or answered and keeps what was known`() {
        val ringing = null.updated("com.whatsapp", Direction.INCOMING, "+15550100", null, inProgress = false, over = false, now = 5)
        assertNull(ringing.from)
        val answered = ringing.updated("com.whatsapp", Direction.INCOMING, "+15550100", "Dana", inProgress = true, over = false, now = 8)
        assertEquals(8L, answered.from)
        // The last report of a call can come without its details.
        val ended = answered.updated(null, Direction.UNKNOWN, null, null, inProgress = false, over = true, now = 30)
        assertEquals(AppCall("com.whatsapp", Direction.INCOMING, "+15550100", "Dana", 8, 30), ended)
        // A later report does not move the start or the end.
        assertEquals(ended, ended.updated(null, Direction.UNKNOWN, null, null, inProgress = true, over = true, now = 99))
    }

    @Test
    fun `a number in place of a name is not a name`() {
        assertEquals("Dana", callerName(" Dana "))
        assertEquals("Mum 2", callerName("Mum 2"))
        assertEquals("❤", callerName("❤"))
        assertNull(callerName("+1 555-0100"))
        assertNull(callerName("  "))
        assertNull(callerName(null))
    }

    @Test
    fun `an ended call is forgotten after a minute`() {
        AppCallBook.clear()
        val key = Any()
        AppCallBook.put(key, call("Dana", 0, 30 * second), now = 30 * second)
        AppCallBook.forget(now = 30 * second + AppCallBook.KEEP_MS)
        assertEquals("Dana", AppCallBook.get(key)?.name)
        AppCallBook.forget(now = 30 * second + AppCallBook.KEEP_MS + 1)
        assertNull(AppCallBook.get(key))
        // A call in progress is kept however long it lasts.
        AppCallBook.put(key, call("Noa", 0, null), now = 0)
        AppCallBook.forget(now = 3600 * second)
        assertEquals("Noa", AppCallBook.get(key)?.name)
        AppCallBook.clear()
    }
}
