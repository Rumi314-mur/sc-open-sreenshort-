package com.example.screenrecorder

import android.graphics.Bitmap
import android.os.SystemClock
import android.text.format.Formatter
import android.util.Size
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private val Light = lightColorScheme(
    primary = Color(0xFF9E303B), onPrimary = Color.White,
    secondaryContainer = Color(0xFFFFDADC), onSecondaryContainer = Color(0xFF410812),
    surface = Color(0xFFFFF8F7), onSurface = Color(0xFF24191A),
    surfaceContainer = Color(0xFFF8E9E8), surfaceContainerLow = Color(0xFFFFF0EF),
    onSurfaceVariant = Color(0xFF584647), outline = Color(0xFF897273)
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFAEB4), onPrimary = Color(0xFF5F1120),
    secondaryContainer = Color(0xFF6C2530), onSecondaryContainer = Color(0xFFFFDADC),
    surface = Color(0xFF1C1517), onSurface = Color(0xFFF2E2E3),
    surfaceContainer = Color(0xFF2B2023), surfaceContainerLow = Color(0xFF251B1E),
    onSurfaceVariant = Color(0xFFDDC1C3), outline = Color(0xFFA78B8E)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecorderApp(model: RecorderViewModel, onStart: () -> Unit, onStop: () -> Unit, onShare: (SavedRecording) -> Unit) {
    val state by model.recording.collectAsStateWithLifecycle()
    val options by model.options.collectAsStateWithLifecycle()
    val awaiting by model.awaitingConsent.collectAsStateWithLifecycle()
    val space by model.freeBytes.collectAsStateWithLifecycle()
    val videos by model.recordings.collectAsStateWithLifecycle()
    val newest by model.newestFirst.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(0) }
    var playing by remember { mutableStateOf<SavedRecording?>(null) }
    var renaming by remember { mutableStateOf<SavedRecording?>(null) }
    var deleting by remember { mutableStateOf<SavedRecording?>(null) }

    LaunchedEffect(notice) {
        notice?.let { snackbar.showSnackbar(it); model.showNotice(null) }
    }
    LaunchedEffect(state, tab) {
        val error = state as? RecordingState.Error
        if (error != null && tab == 1) snackbar.showSnackbar(error.message)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playing = null }

    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbar) }
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                    Text("Screen Recorder", Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
                        Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Record") })
                        Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Recordings") })
                    }
                    if (tab == 0) {
                        Home(state, options, awaiting, space, model::setMicrophone, model::setResolution, onStart, onStop)
                    } else {
                        Library(videos, newest, model::sort, { playing = it }, onShare, { renaming = it }, { deleting = it })
                    }
                }
            }
        }
        playing?.let { Player(it, { playing = null }, model::showNotice) }
        renaming?.let { video ->
            RenameDialog(video, onDismiss = { renaming = null }) { name ->
                renaming = null
                model.rename(video, name)
            }
        }
        deleting?.let { video ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text("Delete recording?") },
                text = { Text(video.name) },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
                confirmButton = {
                    TextButton(onClick = { deleting = null; model.delete(video) }) { Text("Delete") }
                }
            )
        }
    }
}

@Composable
private fun Home(
    state: RecordingState,
    options: RecorderOptions,
    awaiting: Boolean,
    freeBytes: Long?,
    onMicrophone: (Boolean) -> Unit,
    onResolution: (Resolution) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val context = LocalContext.current
    val active = state as? RecordingState.Recording
    val starting = state == RecordingState.Starting
    val stopping = state == RecordingState.Stopping
    val busy = starting || stopping || active != null
    val stopAvailable = active != null || starting
    var elapsed by remember(active) { mutableLongStateOf(active?.elapsed() ?: 0) }
    LaunchedEffect(active) {
        if (active != null) {
            while (isActive) {
                elapsed = SystemClock.elapsedRealtime() - active.startedAt
                delay(1_000 - elapsed % 1_000)
            }
        }
    }
    val status = when {
        awaiting -> "Waiting for permission"
        starting -> "Starting recording"
        stopping -> "Saving recording"
        active != null -> "Recording"
        state is RecordingState.Error -> "Ready to try again"
        else -> "Ready to record"
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(status, style = MaterialTheme.typography.titleMedium)
                Text(formatDuration(elapsed), style = MaterialTheme.typography.displaySmall,
                    fontFamily = FontFamily.Monospace)
                if (active != null) {
                    Text("${active.width} × ${active.height} · 30 FPS", style = MaterialTheme.typography.bodyMedium)
                }
                val label = if (stopAvailable || stopping) "Stop recording" else "Start recording"
                Button(
                    onClick = if (stopAvailable) onStop else onStart,
                    enabled = !awaiting && !stopping,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB32338), contentColor = Color.White),
                    modifier = Modifier.size(80.dp).semantics { contentDescription = label },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Box(Modifier.size(26.dp).background(Color.White,
                        if (stopAvailable || stopping) RoundedCornerShape(5.dp) else CircleShape))
                }
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
        if (state is RecordingState.Error && !awaiting) {
            Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Text("Audio source", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!options.microphone, { onMicrophone(false) }, { Text("Silent") }, enabled = !busy && !awaiting)
            FilterChip(options.microphone, { onMicrophone(true) }, { Text("Microphone") }, enabled = !busy && !awaiting)
        }
        Text("Resolution", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(options.resolution == Resolution.HD, { onResolution(Resolution.HD) },
                { Text("720p") }, enabled = !busy && !awaiting)
            FilterChip(options.resolution == Resolution.FULL_HD, { onResolution(Resolution.FULL_HD) },
                { Text("1080p") }, enabled = !busy && !awaiting)
        }
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Available storage", style = MaterialTheme.typography.labelLarge)
                Text(freeBytes?.let { Formatter.formatFileSize(context, it) } ?: "Unavailable",
                    style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun Library(
    videos: List<SavedRecording>,
    newest: Boolean,
    sort: () -> Unit,
    play: (SavedRecording) -> Unit,
    share: (SavedRecording) -> Unit,
    rename: (SavedRecording) -> Unit,
    delete: (SavedRecording) -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = sort) { Text(if (newest) "Newest first ▾" else "Oldest first ▾") }
        }
        if (videos.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No recordings yet", style = MaterialTheme.typography.titleMedium)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(videos, key = { it.uri.toString() }) { video ->
                    VideoCard(video, { play(video) }, { share(video) }, { rename(video) }, { delete(video) })
                }
            }
        }
    }
}

@Composable
private fun VideoCard(video: SavedRecording, play: () -> Unit, share: () -> Unit, rename: () -> Unit, delete: () -> Unit) {
    val context = LocalContext.current
    val thumbnail by produceState<Bitmap?>(initialValue = null, video.uri, video.bytes) {
        value = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.loadThumbnail(video.uri, Size(240, 144), null)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
    }
    var menu by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(width = 84.dp, height = 64.dp).clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center
                ) {
                    thumbnail?.let {
                        Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } ?: Text("MP4", style = MaterialTheme.typography.labelMedium)
                }
                Column(Modifier.weight(1f)) {
                    Text(video.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text("${formatDuration(video.duration)} · ${Formatter.formatFileSize(context, video.bytes)}",
                        style = MaterialTheme.typography.bodySmall)
                    Text(remember(video.createdAt) {
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(video.createdAt))
                    }, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Start) {
                TextButton(onClick = play) { Text("Play") }
                TextButton(onClick = share) { Text("Share") }
                Box {
                    TextButton(onClick = { menu = true }) { Text("More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; rename() })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; delete() })
                    }
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(video: SavedRecording, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable(video.uri.toString()) { mutableStateOf(video.name.removeSuffix(".mp4")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename recording") },
        text = { OutlinedTextField(name, { name = it }, label = { Text("File name") }, singleLine = true) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text("Save") } }
    )
}

@Composable
private fun Player(video: SavedRecording, onDismiss: () -> Unit, showNotice: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(video.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            AndroidView(
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).background(Color.Black),
                factory = { context ->
                    VideoView(context).apply {
                        setMediaController(MediaController(context))
                        setOnErrorListener { _, _, _ ->
                            showNotice("Couldn’t play this recording.")
                            onDismiss()
                            true
                        }
                        setVideoURI(video.uri)
                        start()
                    }
                },
                onRelease = { it.stopPlayback() }
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

private fun formatDuration(milliseconds: Long): String {
    val seconds = (milliseconds / 1_000).coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
}
