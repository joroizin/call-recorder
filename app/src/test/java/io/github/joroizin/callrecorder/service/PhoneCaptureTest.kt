package io.github.joroizin.callrecorder.service

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneCaptureTest {

    private fun step(state: PhoneCapture, audio: CallAudio, microphone: Boolean = true) =
        phoneCaptureStep(state, audio, microphone)

    @Test
    fun `an ordinary phone call is captured from the start`() {
        assertEquals(PhoneCaptureStep.OPEN, step(PhoneCapture.IDLE, CallAudio.TELEPHONY))
        // The audio mode can lag behind the call state; the telephony audio is the best guess.
        assertEquals(PhoneCaptureStep.OPEN, step(PhoneCapture.IDLE, CallAudio.NEITHER))
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.OPENING, CallAudio.TELEPHONY))
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.RUNNING, CallAudio.TELEPHONY))
    }

    @Test
    fun `a call the phone handles like an internet call is not read from the telephony audio`() {
        assertEquals(PhoneCaptureStep.HOLD, step(PhoneCapture.IDLE, CallAudio.INTERNET))
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.HELD, CallAudio.INTERNET))
    }

    @Test
    fun `a capture is let go when the call moves off the telephony audio`() {
        // Wi-Fi calling on a Galaxy S23 Ultra starts "in call" and switches about a second later.
        assertEquals(PhoneCaptureStep.RELEASE, step(PhoneCapture.RUNNING, CallAudio.INTERNET))
        // The switch can also come while the capture is still being opened.
        assertEquals(PhoneCaptureStep.RELEASE, step(PhoneCapture.OPENING, CallAudio.INTERNET))
    }

    @Test
    fun `a held capture opens once the call is on the telephony audio`() {
        assertEquals(PhoneCaptureStep.OPEN, step(PhoneCapture.HELD, CallAudio.TELEPHONY))
        // The call ending is not a reason to open it.
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.HELD, CallAudio.NEITHER))
    }

    @Test
    fun `the end of the call leaves a running capture alone`() {
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.RUNNING, CallAudio.NEITHER))
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.OPENING, CallAudio.NEITHER))
    }

    @Test
    fun `a capture that is over stays over`() {
        for (audio in CallAudio.entries) {
            assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.OVER, audio))
            assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.OVER, audio, microphone = false))
        }
    }

    @Test
    fun `without a microphone recording the capture is all there is`() {
        assertEquals(PhoneCaptureStep.OPEN, step(PhoneCapture.IDLE, CallAudio.INTERNET, microphone = false))
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.RUNNING, CallAudio.INTERNET, microphone = false))
        assertEquals(PhoneCaptureStep.NOTHING, step(PhoneCapture.OPENING, CallAudio.INTERNET, microphone = false))
    }
}
