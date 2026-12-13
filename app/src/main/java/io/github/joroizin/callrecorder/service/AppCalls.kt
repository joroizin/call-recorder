package io.github.joroizin.callrecorder.service

/**
 * What Android's call service says about the calls on the phone right now: [any] counts every
 * call it knows about, [phone] only those the phone itself handles, which are carrier calls,
 * Wi-Fi calling included.
 */
data class TelecomCalls(val any: Boolean, val phone: Boolean)

/**
 * Whether a phone that is off the hook is in an app's own call and not in a phone call.
 *
 * A calling app such as WhatsApp can hand its calls to Android's call service. On phones where
 * it does, the call state reads "off hook" during such a call just as it does during a carrier
 * call. The call is still an internet call: its sound is not on the phone's call audio, it is
 * not in the call log, and whether it is recorded is the user's choice under Internet calls.
 *
 * Only a clear answer makes a call an app's call. Without an answer ([calls] is null), or while
 * the phone's call audio is in use, it is a phone call as before: a phone call that is mistaken
 * for an internet call would go unrecorded for everyone who has internet calls turned off.
 *
 * No Android types, so it runs in unit tests (AppCallsTest).
 */
fun offHookForAppCall(calls: TelecomCalls?, onTelephonyAudio: Boolean): Boolean =
    calls != null && calls.any && !calls.phone && !onTelephonyAudio
