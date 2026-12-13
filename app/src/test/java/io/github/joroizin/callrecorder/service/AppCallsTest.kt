package io.github.joroizin.callrecorder.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCallsTest {

    @Test
    fun `a call that only the calling app handles is an app's call`() {
        // A WhatsApp call on a Galaxy S23 Ultra: off hook, and Android knows of no phone call.
        assertTrue(offHookForAppCall(TelecomCalls(any = true, phone = false), onTelephonyAudio = false))
    }

    @Test
    fun `a carrier call is a phone call, also next to an app's call`() {
        assertFalse(offHookForAppCall(TelecomCalls(any = true, phone = true), onTelephonyAudio = false))
        assertFalse(offHookForAppCall(TelecomCalls(any = true, phone = true), onTelephonyAudio = true))
    }

    @Test
    fun `without a clear answer it stays a phone call`() {
        // Android could not be asked.
        assertFalse(offHookForAppCall(null, onTelephonyAudio = false))
        // Off hook, yet Android knows of no call at all: nothing says it is an app's call.
        assertFalse(offHookForAppCall(TelecomCalls(any = false, phone = false), onTelephonyAudio = false))
        // The phone's call audio is in use, which only a phone call does.
        assertFalse(offHookForAppCall(TelecomCalls(any = true, phone = false), onTelephonyAudio = true))
    }
}
