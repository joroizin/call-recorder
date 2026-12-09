package io.github.joroizin.callrecorder.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoipAppSelectionTest {

    /**
     * Drives a [VoipAppSelection] the way the accessibility service does: every change of the
     * call state goes to onCallState, an internet call that is not being recorded is credited to
     * an app, and a second later it is decided whether to record it.
     */
    private class Phone(private val turnedOff: Set<String> = emptySet()) {
        val selection = VoipAppSelection()
        private var now = 0L
        private var recording = false

        fun front(app: String) = selection.onForegroundApp(app)

        fun later(ms: Long) {
            now += ms
        }

        /** Returns whether an internet call is being recorded after this change. */
        fun state(phone: Boolean = false, voip: Boolean = false): Boolean {
            selection.onCallState(phone, voip, now)
            if (!phone && !voip) recording = false
            if (voip && !phone && !recording && !selection.skipped) {
                selection.onVoipDetected(now)
                later(1_000)
                recording = selection.decide(turnedOff).record
            }
            return recording
        }

        fun internetCall() = state(voip = true)
        fun phoneCall() = state(phone = true)
        fun quiet() = state()
    }

    private val whatsapp = "com.whatsapp"
    private val discord = "com.discord"
    private val browser = "com.android.chrome"
    private val minute = 60_000L

    // ---- the rule: recorded unless the app is turned off -----------------------------------

    @Test
    fun `a call from an app that is not turned off is recorded`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(whatsapp)
        assertTrue(phone.internetCall())
        assertEquals(whatsapp, phone.selection.callApp)
    }

    @Test
    fun `a call from an app that is not a calling app is recorded`() {
        // A meeting in a browser, a game with voice chat. Nothing about the app itself, such as
        // the permissions it holds, may stop a recording: only its switch in Settings does.
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(browser)
        assertTrue(phone.internetCall())
    }

    @Test
    fun `a call is recorded when the app is not known`() {
        // No window event yet, for example right after the service was switched on.
        val phone = Phone(turnedOff = setOf(discord))
        assertTrue(phone.internetCall())
        assertNull(phone.selection.callApp)
    }

    @Test
    fun `a call from a turned off app is not recorded`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(discord)
        assertFalse(phone.internetCall())
        assertTrue(phone.selection.skipped)
    }

    @Test
    fun `the decision names the app so that Settings can list it`() {
        val selection = VoipAppSelection()
        selection.onForegroundApp(discord)
        selection.onCallState(phoneActive = false, voipActive = true, now = 0)
        selection.onVoipDetected(now = 0)
        assertEquals(VoipDecision(discord, record = false), selection.decide(setOf(discord)))
        assertEquals(VoipDecision(discord, record = true), VoipAppSelection().run {
            onForegroundApp(discord)
            decide(emptySet())
        })
    }

    // ---- settled once per call --------------------------------------------------------------

    @Test
    fun `a turned off call stays off when another app comes to the front`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(discord)
        assertFalse(phone.internetCall())
        phone.front(browser)
        // The audio mode reports the same call again.
        assertFalse(phone.internetCall())
        assertEquals(discord, phone.selection.callApp)
    }

    @Test
    fun `a recorded call keeps its app when a turned off app comes to the front`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(whatsapp)
        assertTrue(phone.internetCall())
        phone.front(discord)
        assertTrue(phone.internetCall())
        assertEquals(whatsapp, phone.selection.callApp)
        assertTrue(phone.selection.decide(setOf(discord)).record)
    }

    @Test
    fun `the next call belongs to the app in front then`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(discord)
        assertFalse(phone.internetCall())
        phone.quiet()
        assertFalse(phone.selection.skipped)

        phone.front(whatsapp)
        assertTrue(phone.internetCall())
        assertEquals(whatsapp, phone.selection.callApp)

        phone.quiet()
        phone.front(discord)
        assertFalse(phone.internetCall())
    }

    @Test
    fun `an app that shows up just after the call is detected is the call's app`() {
        val selection = VoipAppSelection()
        selection.onCallState(phoneActive = false, voipActive = true, now = 0)
        selection.onVoipDetected(now = 0)
        assertNull(selection.callApp)

        selection.onForegroundApp(discord)
        assertFalse(selection.decide(setOf(discord)).record)
        assertEquals(discord, selection.callApp)
    }

    // ---- a phone call interrupts an internet call -------------------------------------------

    @Test
    fun `a turned off call stays off after a phone call interrupts it`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(discord)
        assertFalse(phone.internetCall())

        phone.phoneCall()
        phone.later(3 * minute)
        // The phone call ends with another app in front and the audio mode bouncing.
        phone.front(browser)
        phone.quiet()
        phone.later(500)
        assertFalse(phone.internetCall())
        assertEquals(discord, phone.selection.callApp)
    }

    @Test
    fun `a turned off call stays off when ringing ended it before the phone call was answered`() {
        // The ringtone takes the audio mode first, so the internet call looks over for as long
        // as the phone rings, and only then does the phone call become active.
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(discord)
        assertFalse(phone.internetCall())

        phone.quiet()
        phone.later(20_000)
        phone.phoneCall()
        phone.later(3 * minute)
        phone.front(browser)
        assertFalse(phone.internetCall())
        assertEquals(discord, phone.selection.callApp)
    }

    @Test
    fun `a recorded call is recorded again after a phone call interrupts it`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(whatsapp)
        assertTrue(phone.internetCall())

        phone.quiet()
        phone.phoneCall()
        phone.later(minute)
        // A turned-off app in front must not take the resumed call over.
        phone.front(discord)
        assertTrue(phone.internetCall())
        assertEquals(whatsapp, phone.selection.callApp)
    }

    @Test
    fun `a phone call that interrupted nothing does not pass an old app on`() {
        // Yesterday's call from a turned-off app must not decide about today's call.
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(discord)
        assertFalse(phone.internetCall())
        phone.quiet()

        phone.later(60 * minute)
        phone.phoneCall()
        phone.later(minute)
        phone.quiet()

        phone.later(10_000)
        phone.front(whatsapp)
        assertTrue(phone.internetCall())
        assertEquals(whatsapp, phone.selection.callApp)
    }

    @Test
    fun `an interrupted call is forgotten two minutes after everything went quiet`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.front(discord)
        assertFalse(phone.internetCall())
        phone.phoneCall()
        phone.later(minute)
        phone.quiet()

        phone.later(VoipAppSelection.RESUME_WINDOW_MS)
        phone.front(whatsapp)
        assertTrue(phone.internetCall())
        assertEquals(whatsapp, phone.selection.callApp)
    }

    @Test
    fun `a phone call alone leaves nothing behind`() {
        val phone = Phone(turnedOff = setOf(discord))
        phone.phoneCall()
        phone.later(minute)
        phone.quiet()
        assertFalse(phone.selection.skipped)
        assertNull(phone.selection.callApp)

        phone.front(whatsapp)
        assertTrue(phone.internetCall())
    }

    // ---- windows that are never the app of a call -------------------------------------------

    @Test
    fun `ordinary apps can be the app of a call`() {
        for (pkg in listOf(whatsapp, discord, browser, "org.thoughtcrime.securesms")) {
            assertTrue(pkg, VoipAppSelection.canBeCallingApp(pkg, OWN))
        }
    }

    @Test
    fun `system windows, keyboards, the dialer and this app are never the app of a call`() {
        val never = listOf(
            null,
            "",
            OWN,
            "android",
            "com.android.systemui",
            "com.google.android.inputmethod.latin",
            "com.google.android.dialer",
            "com.samsung.android.incallui",
            "com.android.server.telecom",
        )
        for (pkg in never) assertFalse("$pkg", VoipAppSelection.canBeCallingApp(pkg, OWN))
    }

    private companion object {
        const val OWN = "io.github.joroizin.callrecorder"
    }
}
