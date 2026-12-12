package io.github.joroizin.callrecorder.service

/** How the phone is carrying the call right now, as told by Android's audio mode. */
enum class CallAudio {
    /** "In call": the sound runs through the phone's telephony audio. */
    TELEPHONY,

    /** "In communication": the phone handles the call the way it handles an internet call. */
    INTERNET,

    /** Any other mode, such as the moments before and after a call. */
    NEITHER,
}

/** Where the high quality capture of a phone call stands. */
enum class PhoneCapture {
    /** Not started yet. */
    IDLE,

    /** Waiting for the call to be on the phone's telephony audio. */
    HELD,

    /** Being opened in the capture process. */
    OPENING,

    /** Reading the telephony audio. */
    RUNNING,

    /** Finished for this call: it failed, was never possible, or was let go after it had run. */
    OVER,
}

enum class PhoneCaptureStep { NOTHING, HOLD, OPEN, RELEASE }

/**
 * What to do with the high quality capture of a phone call.
 *
 * High quality reads a phone call from the phone's telephony audio. Some calls that arrive as
 * phone calls are not there: Wi-Fi calling on some phones (Samsung, for one) and calls that an
 * app such as WhatsApp hands to the system's call handling. The phone runs those in the
 * "in communication" audio mode, often switching to it a moment after the call has started, and
 * its telephony audio stays silent.
 *
 * Reading it anyway is worse than useless. On a Galaxy S23 Ultra (Android 17) the microphone
 * recording that runs alongside as the safety net delivers silence for as long as the telephony
 * audio is open, so the call is lost altogether. Hence the rule: the telephony audio is read
 * only while the call is not in that mode. A capture that is open when the call moves there is
 * let go, and one that was held back is opened if the call moves to the telephony audio later.
 *
 * Without a microphone recording there is nothing to protect, and the capture is all there is.
 *
 * No Android types, so it runs in unit tests (PhoneCaptureTest). For [PhoneCapture.OPENING] the
 * answer applies to the moment the capture has been opened: a request that is under way cannot
 * be taken back.
 */
fun phoneCaptureStep(state: PhoneCapture, audio: CallAudio, microphoneRecording: Boolean): PhoneCaptureStep {
    val offTelephonyAudio = audio == CallAudio.INTERNET && microphoneRecording
    return when (state) {
        PhoneCapture.IDLE -> if (offTelephonyAudio) PhoneCaptureStep.HOLD else PhoneCaptureStep.OPEN
        PhoneCapture.HELD -> if (audio == CallAudio.TELEPHONY) PhoneCaptureStep.OPEN else PhoneCaptureStep.NOTHING
        PhoneCapture.OPENING, PhoneCapture.RUNNING ->
            if (offTelephonyAudio) PhoneCaptureStep.RELEASE else PhoneCaptureStep.NOTHING
        PhoneCapture.OVER -> PhoneCaptureStep.NOTHING
    }
}
