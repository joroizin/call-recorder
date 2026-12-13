package io.github.joroizin.callrecorder.service

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import io.github.joroizin.callrecorder.app
import io.github.joroizin.callrecorder.data.DiagLog
import io.github.joroizin.callrecorder.data.Direction

/**
 * Learns who an app's call is with, for the setting "Names for internet calls".
 *
 * A calling app such as WhatsApp can hand its calls to Android's call service. Android does not
 * put those calls in the call log, so a recording of one has no number or name to show. The call
 * service itself knows them, and tells an app that is allowed to follow the calls in progress
 * (the app-op MANAGE_ONGOING_CALLS) by connecting to a service like this one for as long as a
 * call lasts.
 *
 * Android reports every call here, phone calls included. This service looks only at the calls a
 * calling app handed over, and only reads: it never answers, ends or changes a call. What it
 * learns goes to [AppCallBook], in memory, and from there onto the recording of that call if one
 * was made. Phone calls get their details from the call log as before.
 *
 * It is disabled in the manifest, so Android cannot connect to it; turning the setting on
 * enables it ([AppCallAccess]). It has no call screen (IN_CALL_SERVICE_UI is false).
 */
class AppCallService : InCallService() {

    /** The calls being followed, each with its key in [AppCallBook]. */
    private val keys = HashMap<Call, Any>()

    private val callback = object : Call.Callback() {
        override fun onDetailsChanged(call: Call, details: Call.Details) = look(call)
        override fun onStateChanged(call: Call, state: Int) = look(call)
    }

    override fun onCallAdded(call: Call) {
        // Details are only of use on a recording, and only internet calls get theirs from here.
        val settings = app.settings.flow.value
        if (!settings.appCallNames || !settings.recordVoipCalls) return
        if (call.details?.hasProperty(Call.Details.PROPERTY_SELF_MANAGED) != true) return
        keys[call] = Any()
        call.registerCallback(callback)
        look(call)
    }

    override fun onCallRemoved(call: Call) {
        if (call !in keys) return
        call.unregisterCallback(callback)
        look(call, removed = true)
        val known = AppCallBook.get(keys.remove(call) ?: return) ?: return
        // Which details there were, never the details themselves: the log holds no names or numbers.
        DiagLog.log(
            "app call from ${known.app}: direction ${known.direction}, " +
                "number ${if (known.number != null) "given" else "not given"}, " +
                "name ${if (known.name != null) "given" else "not given"}"
        )
        main.postDelayed({ AppCallBook.forget(SystemClock.elapsedRealtime()) }, AppCallBook.KEEP_MS + 1_000)
    }

    private fun look(call: Call, removed: Boolean = false) {
        val key = keys[call] ?: return
        val details = call.details ?: return
        val now = SystemClock.elapsedRealtime()
        val state = details.state
        // A number only from a telephone address that the app lets be shown. Some apps put an
        // account or an internal id in the address instead.
        val number = details.handle
            ?.takeIf { it.scheme == PhoneAccount.SCHEME_TEL && details.handlePresentation == TelecomManager.PRESENTATION_ALLOWED }
            ?.schemeSpecificPart?.takeIf { it.isNotBlank() }
        // The name from the user's contacts as Android found it, else the one the app gives.
        val name = details.contactDisplayName?.takeIf { it.isNotBlank() }
            ?: callerName(details.callerDisplayName)
                ?.takeIf { details.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED }
        val seen = AppCallBook.get(key).updated(
            app = details.accountHandle?.componentName?.packageName,
            direction = when (details.callDirection) {
                Call.Details.DIRECTION_INCOMING -> Direction.INCOMING
                Call.Details.DIRECTION_OUTGOING -> Direction.OUTGOING
                else -> Direction.UNKNOWN
            },
            number = number,
            name = name,
            inProgress = state == Call.STATE_DIALING || state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING,
            over = removed || state == Call.STATE_DISCONNECTED,
            now = now,
        )
        AppCallBook.put(key, seen, now)
    }

    private companion object {
        val main = Handler(Looper.getMainLooper())
    }
}

/**
 * The setting "Names for internet calls": whether Android may tell this app about the calls in
 * progress, and turning that on and off.
 *
 * Android allows it through the app-op MANAGE_ONGOING_CALLS, which no ordinary app can give
 * itself and which has no screen in Android's settings. The ADB shell user can set it, so
 * turning the setting on asks the Shizuku capture process to do that, once. From a computer the
 * same is done with `adb shell appops set <package> MANAGE_ONGOING_CALLS allow`.
 */
object AppCallAccess {
    private const val OP = "android:manage_ongoing_calls"

    /** Whether Android has been told to let this app follow the calls in progress. */
    fun allowed(context: Context): Boolean = try {
        context.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(OP, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }

    /** The setting is on and Android goes along with it. */
    fun working(context: Context): Boolean = context.app.settings.flow.value.appCallNames && allowed(context)

    /**
     * Turns the setting on. Calls [done] on the main thread: with null when it is on, else with
     * what the user has to know about why it is not.
     */
    fun turnOn(context: Context, done: (problem: String?) -> Unit) {
        val app = context.app
        fun finish() {
            enableService(app, true)
            app.settings.update { it.copy(appCallNames = true) }
            DiagLog.log("names for internet calls: on")
            done(null)
        }
        if (allowed(app)) return finish()
        when (ShizukuAccess.state(app)) {
            ShizukuAccess.State.NOT_INSTALLED ->
                return done("Shizuku is not installed. Turning this on needs Shizuku, once.")
            ShizukuAccess.State.NOT_RUNNING ->
                return done("Shizuku is not running. Start Shizuku, then turn this on again.")
            ShizukuAccess.State.NOT_ALLOWED -> {
                ShizukuAccess.requestPermission()
                return done("Shizuku has not been allowed to work for Myna. Allow it, then turn this on again.")
            }
            ShizukuAccess.State.READY -> Unit
        }
        inShell(app, allow = true) { error ->
            if (allowed(app)) {
                finish()
            } else {
                DiagLog.log("names for internet calls: Android did not allow it: ${error ?: "no reason given"}")
                done("Android did not allow it on this phone. The diagnostic log says more.")
            }
        }
    }

    /**
     * Turns the setting off: Android can no longer connect to [AppCallService], whatever the
     * app-op says. The app-op is put back as well when Shizuku happens to be running.
     */
    fun turnOff(context: Context) {
        val app = context.app
        app.settings.update { it.copy(appCallNames = false) }
        enableService(app, false)
        AppCallBook.clear()
        DiagLog.log("names for internet calls: off")
        if (allowed(app) && ShizukuAccess.state(app) == ShizukuAccess.State.READY) {
            inShell(app, allow = false) { error ->
                if (error != null) DiagLog.log("names for internet calls: could not take the app-op back: $error")
            }
        }
    }

    private fun enableService(context: Context, enabled: Boolean) {
        try {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, AppCallService::class.java),
                if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP,
            )
        } catch (e: Exception) {
            DiagLog.log("names for internet calls: could not switch the service: $e")
        }
    }

    /**
     * Has the Shizuku process set or reset the app-op, then calls [done] on the main thread with
     * what went wrong, or null. The process is one of its own, apart from the one that captures
     * a call, and is gone again right after.
     */
    private fun inShell(context: Context, allow: Boolean, done: (error: String?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val link = ShellLink(context, purpose = "names for internet calls", tag = "setup")
        if (!link.connect()) return done("Shizuku could not be reached")
        link.whenConnected(SHELL_TIMEOUT_MS) { service ->
            if (service == null) {
                link.disconnect()
                return@whenConnected done("the Shizuku process did not start")
            }
            // A blocking call into the other process: not on the main thread.
            Thread({
                val error = try {
                    service.allowCallDetails(allow)
                } catch (e: Exception) {
                    e.toString()
                }
                main.post {
                    link.disconnect()
                    done(error)
                }
            }, "CallDetailsSetup").apply { isDaemon = true }.start()
        }
    }

    private const val SHELL_TIMEOUT_MS = 8_000L
}
