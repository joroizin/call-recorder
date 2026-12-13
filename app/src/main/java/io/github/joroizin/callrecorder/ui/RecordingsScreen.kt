package io.github.joroizin.callrecorder.ui

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.joroizin.callrecorder.R
import io.github.joroizin.callrecorder.app
import io.github.joroizin.callrecorder.data.CallKind
import io.github.joroizin.callrecorder.data.Direction
import io.github.joroizin.callrecorder.data.Recording
import io.github.joroizin.callrecorder.data.Source
import io.github.joroizin.callrecorder.service.ActiveRecording
import io.github.joroizin.callrecorder.service.Notifications
import io.github.joroizin.callrecorder.service.RecorderAccessibilityService
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingsScreen(status: SetupStatus, onStatusChanged: () -> Unit, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val recordings by app.store.recordings.collectAsStateWithLifecycle()
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    val active by RecorderAccessibilityService.active.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var expandedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingDelete by remember { mutableStateOf<Recording?>(null) }
    var pendingExport by remember { mutableStateOf<Recording?>(null) }

    val layoutDirection = LocalLayoutDirection.current
    val player = remember { PlayerController() }
    var playbackLoad by remember { mutableStateOf<Job?>(null) }
    val playRecording: (Recording) -> Unit = { recording ->
        playbackLoad?.cancel()
        if (!player.toggleCurrent(recording.id)) {
            playbackLoad = scope.launch {
                // Keep ownership in this coroutine even if the screen closes during provider I/O.
                var descriptor: android.os.ParcelFileDescriptor? = null
                try {
                    withContext(Dispatchers.IO) {
                        descriptor = runCatching { app.store.fileOf(recording)?.openForPlayback() }.getOrNull()
                    }
                    val opened = descriptor
                    if (opened != null) player.play(recording.id, opened)
                    else Toast.makeText(context, "Recording is unavailable", Toast.LENGTH_SHORT).show()
                } finally {
                    runCatching { descriptor?.close() }
                }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    // A recording can disappear underneath the player when its retention period runs out.
    LaunchedEffect(recordings) {
        val playing = player.currentId
        if (playing != null && recordings.none { it.id == playing }) player.release()
    }
    LaunchedEffect(player.isPlaying) {
        while (player.isPlaying) {
            player.tick()
            delay(200)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/mp4")
    ) { uri ->
        val recording = pendingExport
        pendingExport = null
        if (uri != null && recording != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)!!.use { out ->
                            app.store.fileOf(recording)?.openInput()!!.use { it.copyTo(out) }
                        }
                    }.isSuccess
                }
                Toast.makeText(context, if (ok) "Copy saved" else "Could not save copy", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val filtered = remember(recordings, query) {
        val q = query.trim()
        if (q.isEmpty()) recordings
        else recordings.filter { it.title.contains(q, ignoreCase = true) || it.number?.contains(q) == true }
    }
    val grouped = remember(filtered) { filtered.groupBy { startOfDay(it.startedAt) } }

    // The banner is added above whatever is on screen, and a list keeps its place when that
    // happens. Bring it into view, unless the user has scrolled down to look at something.
    val listState = rememberLazyListState()
    LaunchedEffect(active != null) {
        if (active != null && listState.firstVisibleItemIndex <= 1) listState.animateScrollToItem(0)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Name or number") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    } else {
                        // The app's full name, the one under the launcher icon. It is long for a
                        // title next to two buttons, so on a narrow screen or with a large font
                        // setting it shrinks to stay on one line instead of wrapping.
                        val titleStyle = MaterialTheme.typography.headlineMedium
                        Text(
                            stringResource(R.string.app_name),
                            style = titleStyle,
                            autoSize = TextAutoSize.StepBased(
                                minFontSize = 18.sp,
                                maxFontSize = titleStyle.fontSize,
                                stepSize = 1.sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                },
                actions = {
                    if (searching) {
                        IconButton(onClick = { searching = false; query = "" }) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = "Close search")
                        }
                    } else {
                        if (recordings.isNotEmpty()) {
                            IconButton(onClick = { searching = true }) {
                                Icon(painterResource(R.drawable.ic_search), contentDescription = "Search")
                            }
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(layoutDirection),
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(layoutDirection),
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            active?.let { recording ->
                item(key = "active") {
                    ActiveBanner(recording, Modifier.padding(horizontal = CARD_MARGIN, vertical = 8.dp))
                }
            }
            if (!status.ready || (!status.complete && !settings.hideSetupHints)) {
                item(key = "setup") {
                    SetupCard(
                        status = status,
                        onStatusChanged = onStatusChanged,
                        showCompleted = false,
                        modifier = Modifier.padding(horizontal = CARD_MARGIN, vertical = 8.dp),
                        onDismiss = { app.settings.update { it.copy(hideSetupHints = true) } },
                    )
                }
            }
            if (filtered.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        when {
                            recordings.isNotEmpty() -> "No recordings match “${query.trim()}”."
                            !status.ready -> "Recordings will appear here once setup is finished."
                            !settings.recordPhoneCalls && !settings.recordVoipCalls ->
                                "Automatic recording is turned off in settings."
                            else -> "Ready. Your next call will be recorded automatically and appear here."
                        }
                    )
                }
            }
            grouped.forEach { (day, list) ->
                item(key = "day-$day") { SectionLabel(dayLabel(day)) }
                itemsIndexed(list, key = { _, recording -> recording.id }) { index, recording ->
                    RecordingRow(
                        recording = recording,
                        // The rows of one day form one card: round only its outer corners.
                        shape = groupShape(first = index == 0, last = index == list.lastIndex),
                        expanded = expandedId == recording.id,
                        player = player,
                        onPlay = { playRecording(recording) },
                        onToggleExpanded = {
                            expandedId = if (expandedId == recording.id) null else recording.id
                        },
                        onShare = {
                            scope.launch {
                                val uri = withContext(Dispatchers.IO) {
                                    runCatching { app.store.fileOf(recording)?.shareUri() }.getOrNull()
                                }
                                if (uri != null) share(context, uri)
                                else Toast.makeText(context, "Recording is unavailable", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onExport = {
                            scope.launch {
                                val name = withContext(Dispatchers.IO) { app.store.fileOf(recording)?.displayName }
                                if (name != null) {
                                    pendingExport = recording
                                    exportLauncher.launch(name)
                                } else Toast.makeText(context, "Recording is unavailable", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onDelete = { pendingDelete = recording },
                    )
                }
            }
        }
    }

    pendingDelete?.let { recording ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete recording?") },
            text = { Text("The recording of ${recording.title} will be permanently deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    playbackLoad?.cancel()
                    if (player.currentId == recording.id) player.release()
                    pendingDelete = null
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            runCatching { app.store.delete(recording.id) }.getOrDefault(false)
                        }
                        if (!deleted) {
                            Toast.makeText(context, "Could not delete recording. Its entry was kept.", Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ActiveBanner(recording: ActiveRecording, modifier: Modifier = Modifier) {
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(recording) {
        while (true) {
            elapsed = System.currentTimeMillis() - recording.startedAt
            delay(500)
        }
    }
    val colors = appColors
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.live)
            .padding(start = 18.dp, top = 14.dp, end = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(colors.liveDot))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (recording.kind == CallKind.VOIP) "Recording internet call" else "Recording call",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onLive,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    formatDuration(elapsed),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_FIGURES),
                    color = colors.onLive,
                )
                Text(
                    Notifications.qualityLabel(recording.highQuality),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onLiveQuiet,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Button(
            onClick = { RecorderAccessibilityService.instance?.stopByUser() },
            colors = ButtonDefaults.buttonColors(containerColor = colors.onLive, contentColor = colors.liveInk),
            contentPadding = PaddingValues(horizontal = 22.dp),
            modifier = Modifier.height(44.dp),
        ) { Text("Stop", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp)) }
    }
}

@Composable
private fun EmptyState(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 56.dp),
    )
}

private val GROUP_CORNER = 20.dp

private fun groupShape(first: Boolean, last: Boolean): Shape {
    val top = if (first) GROUP_CORNER else 0.dp
    val bottom = if (last) GROUP_CORNER else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

@Composable
private fun RecordingRow(
    recording: Recording,
    shape: Shape,
    expanded: Boolean,
    player: PlayerController,
    onPlay: () -> Unit,
    onToggleExpanded: () -> Unit,
    onShare: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val silent = recording.silencedPercent >= 50
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier
            .padding(horizontal = CARD_MARGIN)
            .fillMaxWidth()
            .clip(shape)
            .background(if (expanded) appColors.cardOpen else appColors.card)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded)
                .heightIn(min = 68.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(
                        when (recording.direction) {
                            Direction.INCOMING -> R.drawable.ic_call_in
                            Direction.OUTGOING -> R.drawable.ic_call_out
                            Direction.UNKNOWN -> R.drawable.ic_phone
                        }
                    ),
                    contentDescription = when (recording.direction) {
                        Direction.INCOMING -> "Incoming call"
                        Direction.OUTGOING -> "Outgoing call"
                        Direction.UNKNOWN -> "Call"
                    },
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    recording.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val time = DateFormat.getTimeFormat(context).format(Date(recording.startedAt))
                val number = recording.number?.takeIf { recording.name != null }
                Text(
                    listOfNotNull(time, number).joinToString("   "),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR_FIGURES),
                    color = quiet,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            if (silent) {
                Icon(
                    painterResource(R.drawable.ic_warning),
                    contentDescription = "Recording is silent",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    formatDuration(recording.durationMs),
                    style = durationStyle,
                    color = if (expanded) MaterialTheme.colorScheme.onSurface else quiet,
                )
                // Marks recordings taken from the call audio itself rather than the microphone.
                if (recording.source == Source.DIRECT) {
                    Text("High quality", style = MaterialTheme.typography.labelSmall, color = appColors.accentText)
                }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp)) {
                if (silent) {
                    Text(
                        "Android silenced the microphone for ${recording.silencedPercent}% of this call, " +
                            "so there may be nothing to hear.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                PlayerBar(recording, player, onPlay)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RowAction(R.drawable.ic_share, "Share", appColors.accentText, onShare)
                    RowAction(R.drawable.ic_save, "Save copy", appColors.accentText, onExport)
                    Spacer(Modifier.weight(1f))
                    RowAction(R.drawable.ic_delete, "Delete", MaterialTheme.colorScheme.error, onDelete)
                }
            }
        }
    }
}

@Composable
private fun RowAction(icon: Int, label: String, color: Color, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = color),
        contentPadding = PaddingValues(horizontal = 10.dp),
        modifier = Modifier.heightIn(min = 44.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun PlayerBar(recording: Recording, player: PlayerController, onPlay: () -> Unit) {
    val isCurrent = player.currentId == recording.id
    val playing = isCurrent && player.isPlaying
    val duration = (if (isCurrent && player.durationMs > 0) player.durationMs.toLong() else recording.durationMs)
        .coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val position = when {
        dragging -> dragValue
        isCurrent -> player.positionMs.toFloat()
        else -> 0f
    }.coerceIn(0f, duration.toFloat())
    val seekable = isCurrent && player.durationMs > 0

    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledIconButton(onClick = onPlay, modifier = Modifier.size(48.dp)) {
            Icon(
                painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = if (playing) "Pause" else "Play",
            )
        }
        Spacer(Modifier.width(4.dp))
        SeekBar(
            value = position,
            max = duration.toFloat(),
            enabled = seekable,
            onSeek = {
                dragging = true
                dragValue = it
            },
            onSeekFinished = {
                player.seekTo(recording.id, dragValue.toInt())
                dragging = false
            },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "${formatDuration(position.toLong())} / ${formatDuration(duration)}",
            style = durationStyle,
        )
    }
}

private val SEEK_HANDLE = 16.dp

/**
 * The player's position: a thin track with a round handle, to tap or drag. Material's slider
 * is much heavier than this row can carry. A screen reader sees it as a slider all the same.
 */
@Composable
private fun SeekBar(
    value: Float,
    max: Float,
    enabled: Boolean,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val rest = appColors.trackRest
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val seek by rememberUpdatedState(onSeek)
    val finish by rememberUpdatedState(onSeekFinished)
    val position = formatDuration(value.toLong())

    fun valueAt(x: Float, width: Int, inset: Float): Float {
        val fraction = ((x - inset) / (width - 2 * inset)).coerceIn(0f, 1f)
        return (if (rtl) 1f - fraction else fraction) * max
    }

    Canvas(
        modifier
            .height(44.dp)
            .semantics {
                contentDescription = "Position"
                stateDescription = position
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..max)
                if (enabled) {
                    setProgress { target ->
                        seek(target.coerceIn(0f, max))
                        finish()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .then(
                if (!enabled) Modifier else Modifier
                    .pointerInput(max, rtl) {
                        val inset = SEEK_HANDLE.toPx()
                        detectTapGestures { at ->
                            seek(valueAt(at.x, size.width, inset))
                            finish()
                        }
                    }
                    // Waits for a sideways movement, so scrolling the list over the bar still scrolls.
                    .pointerInput(max, rtl) {
                        val inset = SEEK_HANDLE.toPx()
                        detectHorizontalDragGestures(
                            onDragStart = { at -> seek(valueAt(at.x, size.width, inset)) },
                            onDragEnd = { finish() },
                            onDragCancel = { finish() },
                        ) { change, _ ->
                            change.consume()
                            seek(valueAt(change.position.x, size.width, inset))
                        }
                    }
            )
    ) {
        val inset = SEEK_HANDLE.toPx()
        val y = size.height / 2
        val span = size.width - 2 * inset
        val fraction = if (max > 0f) (value / max).coerceIn(0f, 1f) else 0f
        val x = inset + span * (if (rtl) 1f - fraction else fraction)
        val start = if (rtl) size.width - inset else inset
        val end = if (rtl) inset else size.width - inset
        val stroke = 4.dp.toPx()
        drawLine(rest, Offset(start, y), Offset(end, y), stroke, StrokeCap.Round)
        if (enabled) drawLine(accent, Offset(start, y), Offset(x, y), stroke, StrokeCap.Round)
        drawCircle(if (enabled) accent else rest, SEEK_HANDLE.toPx() / 2, Offset(x, y))
    }
}

private val durationStyle: TextStyle
    @Composable get() = MaterialTheme.typography.bodyMedium.copy(
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = TABULAR_FIGURES,
    )

private fun share(context: Context, uri: android.net.Uri) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("audio/mp4")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share recording"))
}

private fun formatDuration(ms: Long): String = DateUtils.formatElapsedTime(ms / 1000)

private fun startOfDay(time: Long): Long {
    val calendar = java.util.Calendar.getInstance()
    calendar.timeInMillis = time
    calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
    calendar.set(java.util.Calendar.MINUTE, 0)
    calendar.set(java.util.Calendar.SECOND, 0)
    calendar.set(java.util.Calendar.MILLISECOND, 0)
    return calendar.timeInMillis
}

private fun dayLabel(day: Long): String = when {
    DateUtils.isToday(day) -> "Today"
    DateUtils.isToday(day + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
    else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(Date(day))
}
