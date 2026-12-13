package io.github.joroizin.callrecorder.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import io.github.joroizin.callrecorder.data.Direction
import kotlin.math.abs

data class CallInfo(val direction: Direction, val number: String?, val name: String?)

/**
 * The stretch of the call log in which a call's own entry can be dated. [anchor] is the best
 * guess of when the call was created, [endedAt] when it ended.
 *
 * An entry is dated when its call was created, which for an incoming call is when it started to
 * ring and can be well before [anchor]. It is never before [notBefore], the last moment the
 * phone was free of calls before this one: an older entry belongs to an earlier call. Without
 * that limit a call that has no entry of its own, such as a WhatsApp call, was given the name
 * and number of the call before it.
 */
internal fun callLogWindow(anchor: Long, endedAt: Long, notBefore: Long): LongRange =
    maxOf(anchor - CALL_LOG_WINDOW_BEFORE_MS, notBefore)..endedAt + CALL_LOG_WINDOW_AFTER_MS

/** An incoming call's log entry is dated when it started ringing, not when it was answered. */
internal const val CALL_LOG_WINDOW_BEFORE_MS = 90_000L
internal const val CALL_LOG_WINDOW_AFTER_MS = 2_000L

/**
 * Finds out who a finished call was with by reading the system call log entry that matches the
 * recording's time window. Returns null when nothing matches (yet) or the permission is missing.
 */
object CallInfoResolver {

    fun lookup(context: Context, anchor: Long, endedAt: Long, notBefore: Long): CallInfo? {
        if (!granted(context, Manifest.permission.READ_CALL_LOG)) return null
        val window = callLogWindow(anchor, endedAt, notBefore)
        val from = window.first
        val to = window.last
        var best: CallInfo? = null
        var bestDistance = Long.MAX_VALUE
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE),
                "${CallLog.Calls.DATE} >= ? AND ${CallLog.Calls.DATE} <= ? AND ${CallLog.Calls.TYPE} IN (?, ?)",
                arrayOf(
                    from.toString(),
                    to.toString(),
                    CallLog.Calls.INCOMING_TYPE.toString(),
                    CallLog.Calls.OUTGOING_TYPE.toString(),
                ),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val distance = abs(c.getLong(3) - anchor)
                    if (distance < bestDistance) {
                        bestDistance = distance
                        val number = c.getString(0)?.takeIf { it.isNotBlank() }
                        val direction =
                            if (c.getInt(1) == CallLog.Calls.INCOMING_TYPE) Direction.INCOMING else Direction.OUTGOING
                        best = CallInfo(direction, number, c.getString(2)?.takeIf { it.isNotBlank() })
                    }
                }
            }
        } catch (_: SecurityException) {
            return null
        }
        val found = best ?: return null
        if (found.name == null && found.number != null) {
            return found.copy(name = contactName(context, found.number))
        }
        return found
    }

    /** The name the user's contacts have for [number], if the app may read them. */
    fun contactName(context: Context, number: String): String? {
        if (!granted(context, Manifest.permission.READ_CONTACTS)) return null
        return try {
            context.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) {
            null
        }
    }

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
