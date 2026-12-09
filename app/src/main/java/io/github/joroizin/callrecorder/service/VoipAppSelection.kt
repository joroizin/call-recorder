package io.github.joroizin.callrecorder.service

/** What to do with an internet call, and the app it was credited to (null: not known). */
data class VoipDecision(val app: String?, val record: Boolean)

/**
 * Per-app selection for internet calls: which app a call belongs to, and whether it is recorded.
 *
 * The one rule: a call is recorded unless its app is turned off in Settings. An app that is not
 * listed there, or a call whose app is not known, is recorded. Nothing else may stop a recording
 * here, because a call that is silently not recorded is the worst thing this app can do.
 *
 * Android does not say which app owns an internet call, so the app is a guess: the one that was
 * in the foreground when the call was detected. It is settled once and kept for the whole call,
 * so switching apps during a call changes nothing.
 *
 * A phone call that interrupts an internet call makes the audio mode leave the internet-call mode
 * and come back, which looks like a second call that starts with the dialer or the home screen in
 * front. Such a call is the interrupted one and keeps its app and its decision.
 *
 * No Android types, so it runs in unit tests (VoipAppSelectionTest). Not thread safe: the service
 * calls it from the main thread only. Times are milliseconds from any clock that never goes back.
 */
class VoipAppSelection(private val resumeWindowMs: Long = RESUME_WINDOW_MS) {

    /** The app in the foreground, from window-state events; null until the first one arrives. */
    var foregroundApp: String? = null
        private set

    /** The app of the internet call in progress; null between calls or when it is not known. */
    var callApp: String? = null
        private set

    /** The internet call in progress is not recorded. Phone calls are never affected. */
    var skipped = false
        private set

    /** The app of the last internet call, and when that call went quiet. */
    private var lastCallApp: String? = null
    private var lastCallEndedAt: Long? = null

    private var phoneWasActive = false
    private var phoneEndedAt: Long? = null

    /** The phone call that is active, or the last one, cut into an internet call. */
    private var phoneInterruptedCall = false

    /**
     * Set while a phone call cut into an internet call that was still known. The call's app and
     * decision then outlive the quiet moments around the phone call, until [holdUntil].
     */
    private var hold = false
    private var holdUntil: Long? = null

    /** A window of [pkg] came to the front. The caller filters out what cannot be a calling app. */
    fun onForegroundApp(pkg: String) {
        foregroundApp = pkg
    }

    /** Call after every change of the call state or the audio mode, before anything else. */
    fun onCallState(phoneActive: Boolean, voipActive: Boolean, now: Long) {
        holdUntil?.let { if (now >= it) endCall(endedAt = it - resumeWindowMs) }

        val callKnown = callApp != null || skipped
        if (phoneActive && !phoneWasActive) {
            // Ringing already takes the audio mode away from the internet call, so by the time
            // the phone call is answered the internet call may look as if it ended a while ago.
            phoneInterruptedCall = callKnown || within(lastCallEndedAt, now)
        }
        if (phoneWasActive && !phoneActive) phoneEndedAt = now
        phoneWasActive = phoneActive
        if (phoneActive && callKnown) hold = true

        when {
            phoneActive || voipActive -> holdUntil = null
            hold -> holdUntil = now + resumeWindowMs
            else -> endCall(endedAt = now)
        }
    }

    /** An internet call was detected and is not being recorded yet: settle whose call it is. */
    fun onVoipDetected(now: Long) {
        if (callApp != null) return
        // Only a phone call that cut into an internet call hands that call's app on. Any other
        // phone call says nothing about the internet call that follows it.
        val resumed = phoneInterruptedCall && within(phoneEndedAt, now)
        creditTo((if (resumed) lastCallApp else null) ?: foregroundApp)
    }

    /**
     * The detection has lasted long enough to be a real call: record it or not. [turnedOff] are
     * the apps switched off in Settings. A "no" is kept until the call is over.
     */
    fun decide(turnedOff: Set<String>): VoipDecision {
        // The first window event can arrive just after the call is detected.
        if (callApp == null) creditTo(foregroundApp)
        val app = callApp
        if (app != null && app in turnedOff) {
            skipped = true
            return VoipDecision(app, record = false)
        }
        return VoipDecision(app, record = true)
    }

    private fun creditTo(app: String?) {
        if (app == null) return
        callApp = app
        lastCallApp = app
    }

    private fun endCall(endedAt: Long) {
        if (callApp != null || skipped) lastCallEndedAt = endedAt
        callApp = null
        skipped = false
        hold = false
        holdUntil = null
    }

    private fun within(since: Long?, now: Long) = since != null && now - since < resumeWindowMs

    /** For the diagnostic log. */
    override fun toString() =
        "app=$callApp, foreground=$foregroundApp, last=$lastCallApp, skipped=$skipped, " +
            "afterPhoneCall=$phoneInterruptedCall, held=$hold"

    companion object {
        /** How long after a phone call an internet call still counts as the one it interrupted. */
        const val RESUME_WINDOW_MS = 120_000L

        /**
         * Whether a window of [pkg] can belong to the app of an internet call. System windows,
         * keyboards, the dialer and this app come to the front during other apps' calls. The home
         * screen is another such window; the service checks for it, as it needs the package
         * manager to know which app that is.
         */
        fun canBeCallingApp(pkg: String?, ownPackage: String): Boolean = when {
            pkg.isNullOrEmpty() || pkg == ownPackage -> false
            pkg == "android" || pkg == "com.android.systemui" -> false
            pkg.contains("inputmethod") -> false
            pkg.contains("dialer") || pkg.contains("incallui") || pkg == "com.android.server.telecom" -> false
            else -> true
        }
    }
}
