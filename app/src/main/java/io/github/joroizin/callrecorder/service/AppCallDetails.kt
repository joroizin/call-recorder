package io.github.joroizin.callrecorder.service

import io.github.joroizin.callrecorder.data.Direction

/**
 * What Android's call service said about one call that a calling app handed to it. Times are on
 * the clock that counts since the phone started. Only ever held in memory; see [AppCallBook].
 */
data class AppCall(
    /** Package name of the calling app. */
    val app: String?,
    val direction: Direction,
    val number: String?,
    val name: String?,
    /** When the call was placed or answered; null for a call that has only rung. */
    val from: Long?,
    /** When the call ended; null while it is in progress. */
    val until: Long?,
)

/**
 * This call after one more look at its details at [now]. A detail that was known before stays
 * known: Android may leave it out of a later report, for example once the call has ended.
 */
internal fun AppCall?.updated(
    app: String?,
    direction: Direction,
    number: String?,
    name: String?,
    inProgress: Boolean,
    over: Boolean,
    now: Long,
): AppCall = AppCall(
    app = app ?: this?.app,
    direction = if (direction != Direction.UNKNOWN) direction else this?.direction ?: Direction.UNKNOWN,
    number = number ?: this?.number,
    name = name ?: this?.name,
    from = this?.from ?: now.takeIf { inProgress },
    until = this?.until ?: now.takeIf { over },
)

/**
 * The call that a recording from [from] to [until] is a recording of: the one that was in
 * progress for the largest part of it, if that is at least half. A call that was never answered
 * is not it, and neither is a short call in the middle of a long video meeting.
 */
internal fun appCallFor(calls: Collection<AppCall>, from: Long, until: Long): AppCall? {
    fun shared(call: AppCall): Long {
        val start = call.from ?: return 0
        return minOf(call.until ?: until, until) - maxOf(start, from)
    }
    val best = calls.maxByOrNull { shared(it) } ?: return null
    return best.takeIf { shared(it) > 0 && shared(it) * 2 >= until - from }
}

/**
 * The name a calling app gives for the other person, unless it is only their number: apps put
 * the number there for someone who is not a contact, and a number is not a name.
 */
internal fun callerName(text: String?): String? =
    text?.trim()?.takeIf { it.isNotEmpty() && !(it.any(Char::isDigit) && it.none(Char::isLetter)) }

/**
 * The app calls Android has reported, for as long as one can still belong to a recording: while
 * it is in progress and for [KEEP_MS] after it ended. In memory only. What is written down is
 * the number, name and direction of a call that was recorded, on its recording.
 */
object AppCallBook {
    const val KEEP_MS = 60_000L

    private val calls = HashMap<Any, AppCall>()

    @Synchronized
    fun get(key: Any): AppCall? = calls[key]

    @Synchronized
    fun put(key: Any, call: AppCall, now: Long) {
        forget(now)
        calls[key] = call
    }

    /** The call a recording from [from] to [until] belongs to; see [appCallFor]. */
    @Synchronized
    fun during(from: Long, until: Long): AppCall? = appCallFor(calls.values, from, until)

    /** Drops the calls that ended more than [KEEP_MS] before [now]. */
    @Synchronized
    fun forget(now: Long) {
        calls.values.removeAll { call -> call.until != null && now - call.until > KEEP_MS }
    }

    @Synchronized
    fun clear() = calls.clear()
}
