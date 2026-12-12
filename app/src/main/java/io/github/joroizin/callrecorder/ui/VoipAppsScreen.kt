package io.github.joroizin.callrecorder.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.joroizin.callrecorder.app

/** Well-known internet-calling apps, offered for selection when installed. */
private val KNOWN_VOIP_APPS = linkedMapOf(
    "com.whatsapp" to "WhatsApp",
    "com.whatsapp.w4b" to "WhatsApp Business",
    "org.thoughtcrime.securesms" to "Signal",
    "org.telegram.messenger" to "Telegram",
    "org.telegram.messenger.web" to "Telegram",
    "com.facebook.orca" to "Messenger",
    "com.instagram.android" to "Instagram",
    "com.viber.voip" to "Viber",
    "jp.naver.line.android" to "LINE",
    "com.tencent.mm" to "WeChat",
    "com.discord" to "Discord",
    "com.skype.raider" to "Skype",
    "com.google.android.apps.meetings" to "Google Meet",
    "us.zoom.videomeetings" to "Zoom",
    "com.microsoft.teams" to "Microsoft Teams",
    "com.Slack" to "Slack",
)

private data class VoipAppEntry(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

@Composable
fun VoipAppsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.settings
    val settings by store.flow.collectAsStateWithLifecycle()
    // Rebuilt when a new app has been seen making a call while this screen is open.
    val entries = remember(settings.voipSeenApps) { loadVoipApps(context, settings.voipSeenApps) }

    Scaffold(topBar = { ScreenTopBar("Internet calls: choose apps", onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp)
        ) {
            SectionText(
                "Calls from apps you turn off are not recorded. Every other app is recorded, " +
                    "also one that is not listed. The list shows the calling apps that are " +
                    "installed, and any other app after its first internet call.",
                Modifier.padding(top = 8.dp, bottom = 16.dp),
            )
            if (entries.isEmpty()) {
                SectionText("No calling apps found yet.", Modifier.padding(vertical = 16.dp))
            } else {
                GroupCard {
                    entries.forEach { entry ->
                        SwitchRow(
                            title = entry.label,
                            description = entry.packageName,
                            checked = entry.packageName !in settings.voipDisabledApps,
                            leading = {
                                if (entry.icon != null) {
                                    Image(entry.icon, contentDescription = null, modifier = Modifier.size(40.dp))
                                } else {
                                    Spacer(Modifier.size(40.dp))
                                }
                            },
                        ) { enabled -> store.setVoipAppEnabled(entry.packageName, enabled) }
                    }
                }
            }
        }
    }
}

/**
 * The installed known calling apps, plus every app the service has seen making an internet call.
 * Apps seen but not visible to the package manager (not in the manifest's <queries>) still get a
 * working switch; they are shown by their package name and without an icon.
 */
private fun loadVoipApps(context: Context, seenApps: Set<String>): List<VoipAppEntry> {
    val pm = context.packageManager
    val entries = LinkedHashMap<String, VoipAppEntry>()
    for ((pkg, fallback) in KNOWN_VOIP_APPS) {
        try {
            val info = pm.getApplicationInfo(pkg, 0)
            entries[pkg] = VoipAppEntry(
                packageName = pkg,
                label = pm.getApplicationLabel(info).toString().ifBlank { fallback },
                icon = runCatching { pm.getApplicationIcon(info).toBitmap(120, 120).asImageBitmap() }.getOrNull(),
            )
        } catch (_: PackageManager.NameNotFoundException) {
            // Not installed.
        }
    }
    for (pkg in seenApps.sorted()) {
        if (pkg in entries) continue
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }
        entries[pkg] = VoipAppEntry(
            packageName = pkg,
            label = label,
            icon = runCatching { pm.getApplicationIcon(pkg).toBitmap(120, 120).asImageBitmap() }.getOrNull(),
        )
    }
    return entries.values.sortedBy { it.label.lowercase() }
}
