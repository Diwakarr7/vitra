package app.vitra

import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.provider.MediaStore
import android.widget.Toast
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import android.app.Activity
import android.os.PowerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Vitra engine slice: real import, Media3 hardware playback, Rust
 * ProjectSession commands/snapshots, split/trim/undo/redo, autosave.
 * Visuals frozen per docs/MILESTONE-ENGINE.md.
 */

private val Bg = Color(0xFF0B0D12)
private val Panel = Color(0xFF141822)
private val Panel2 = Color(0xFF1B2130)
private val Ink = Color(0xFFF2F5FA)
private val Muted = Color(0xFF9AA6BA)
private val Accent = Color(0xFF6EE7FF)

/** Last duration-probe report, shown in Diagnostics. */
private val lastProbeReport = mutableStateOf("probe: —")

data class MediaUi(
    val uri: String,
    val name: String,
    val durationMs: Long,
    val thumb: Bitmap?,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Panel)) {
                EditorScreen()
            }
        }
    }
}

@Composable
private fun EditorScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { createEngine() }
    val backend = remember { Media3Backend(context) }
    var session by remember { mutableStateOf<SessionUi?>(null) }
    var media by remember { mutableStateOf<List<MediaUi>>(emptyList()) }
    var selectedClip by remember { mutableStateOf<Long?>(null) }
    var playing by remember { mutableStateOf(false) }
    var playheadMs by remember { mutableLongStateOf(0L) }
    var status by remember { mutableStateOf("") }
    var nextClipId by remember { mutableLongStateOf(1000L) }
    var workspace by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    // Scrub/seek target kept apart from playheadMs: the playback-clock loop
    // must never overwrite a user seek target before it is committed
    // (that made tap/scrub seeks land at the old position or 0).
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    var lastSeekTargetMs by remember { mutableLongStateOf(-1L) }
    var lastSeekAtMs by remember { mutableLongStateOf(0L) }

    /** Tap/drag seek: jump playhead visibly, seek player, keep play state. */
    fun seekToTimeline(ms: Long) {
        val duration = session?.durationMs ?: 0L
        if (duration <= 0) return
        val target = ms.coerceIn(0L, (duration - 1).coerceAtLeast(0L))
        playheadMs = target
        scrubTargetMs = target
        lastSeekTargetMs = target
        lastSeekAtMs = System.currentTimeMillis()
        backend.seekTo(target) // ExoPlayer seek preserves playWhenReady
        status = "Seek ${fmtMs(target)}"
    }
    var diagTick by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }

    fun applySession(next: SessionUi?): Boolean {
        if (next == null) {
            status = "Edit rejected by engine — no change made"
            Toast.makeText(context, status, Toast.LENGTH_LONG).show()
            return false
        }
        session = next
        backend.setPlan(next.segments, next.playbackGeneration)
        return true
    }

    // Load autosave once.
    LaunchedEffect(Unit) {
        val file = File(context.filesDir, "vitra-project.json")
        if (file.exists()) {
            try {
                val root = JSONObject(file.readText())
                val doc = root.getString("document")
                applySession(engine.load(doc))
                val arr = root.optJSONArray("media") ?: JSONArray()
                val restored = mutableListOf<MediaUi>()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    restored += MediaUi(m.getString("uri"), m.getString("name"), m.getLong("durationMs"), null)
                }
                media = restored
                root.optJSONObject("ui")?.let { ui ->
                    playheadMs = ui.optLong("playheadMs", 0)
                    selectedClip = ui.optLong("selectedClip", -1).takeIf { it >= 0 }
                    workspace = ui.optInt("workspace", 0)
                }
                nextClipId = (session?.clips?.maxOfOrNull { it.id } ?: 999) + 1
                status = "Project restored"
                // Re-extract thumbnails and re-probe any zero durations
                // (older autosaves may hold durationMs=0 from a failed probe).
                scope.launch {
                    media = media.map { item ->
                        val uri = Uri.parse(item.uri)
                        val dur = if (item.durationMs > 0) item.durationMs
                            else probeDuration(context, uri)
                        item.copy(durationMs = dur,
                            thumb = item.thumb ?: extractThumb(context, uri))
                    }
                    val unknown = media.count { it.durationMs <= 0 }
                    if (unknown > 0) status =
                        "$unknown restored file(s): duration unknown — tap + to retry probing"
                }
            } catch (t: Throwable) {
                applySession(engine.reset("Untitled"))
                status = "Autosave unreadable, new project"
            }
        } else {
            applySession(engine.reset("Untitled"))
        }
    }

    // Autosave on every document/media change.
    LaunchedEffect(session?.revision, media, playheadMs, selectedClip, workspace) {
        val s = session ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val root = JSONObject()
                .put("document", s.documentJson)
                .put("ui", JSONObject()
                    .put("playheadMs", playheadMs)
                    .put("selectedClip", selectedClip ?: -1)
                    .put("workspace", workspace))
                .put("media", JSONArray().apply {
                    media.forEach {
                        put(JSONObject().put("uri", it.uri).put("name", it.name)
                            .put("durationMs", it.durationMs))
                    }
                })
            File(context.filesDir, "vitra-project.json").writeText(root.toString())
        }
        engine.markSaved()?.let { session = it }
    }

    // Playhead follows the single playback clock (Media3).
    LaunchedEffect(playing) {
        while (playing) {
            if (!scrubbing) {
                val pos = backend.positionMs()
                // Hold the tapped position until the decoder catches up,
                // otherwise the playhead snaps back to the pre-seek spot.
                val settling = lastSeekTargetMs >= 0 &&
                    System.currentTimeMillis() - lastSeekAtMs < 800 &&
                    abs(pos - lastSeekTargetMs) > 300
                if (!settling) playheadMs = pos
            }
            delay(50)
        }
    }

    DisposableEffect(Unit) { onDispose { backend.release() } }

    // Preferred refresh rate: request 120Hz playback / 60Hz idle; the OEM
    // whitelist decides (OnePlus gates 144Hz) — actual rate shown in diagnostics.
    LaunchedEffect(playing) {
        (context as? Activity)?.window?.let { window ->
            val attrs = window.attributes
            attrs.preferredRefreshRate = if (playing) 120f else 60f
            window.attributes = attrs
        }
    }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        while (true) { delay(500); diagTick++ }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val added = mutableListOf<MediaUi>()
            for (uri in uris) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (t: Throwable) { /* provider may not grant persistable */ }
                added += probeMedia(context, uri)
            }
            media = media + added
            val unknown = added.count { it.durationMs <= 0 }
            status = if (unknown == 0) "Imported ${added.size} file(s) — tap + to add"
                else "Imported ${added.size} file(s); $unknown duration unknown — tap + to retry"
            if (unknown > 0) Toast.makeText(context, status, Toast.LENGTH_LONG).show()
        }
    }

    val s = session
    Column(
        Modifier.fillMaxSize().background(Bg)
            .focusRequester(focusRequester).focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val ctrl = event.isCtrlPressed
                when {
                    ctrl && event.key == Key.Z && event.isShiftPressed ->
                        { applySession(engine.redo()); true }
                    ctrl && event.key == Key.Z ->
                        { applySession(engine.undo()); true }
                    event.key == Key.Spacebar -> {
                        if (playing) backend.pause() else backend.play()
                        playing = !playing; true
                    }
                    event.key == Key.J -> { backend.seekTo((playheadMs - 5000).coerceAtLeast(0)); true }
                    event.key == Key.K -> { backend.pause(); playing = false; true }
                    event.key == Key.L -> { backend.play(); playing = true; true }
                    event.key == Key.S -> {
                        val id = selectedClip ?: session?.segments
                            ?.find { playheadMs >= it.timelineStartMs && playheadMs < it.timelineEndMs }?.clipId
                        if (id != null) applySession(engine.apply(
                            JSONObject().put("type", "split").put("clip", id)
                                .put("at", playheadMs).toString()))
                        true
                    }
                    event.key == Key.DirectionLeft -> {
                        val t = (playheadMs - 33).coerceAtLeast(0)
                        playheadMs = t; backend.seekTo(t); true
                    }
                    event.key == Key.DirectionRight -> {
                        val t = playheadMs + 33
                        playheadMs = t; backend.seekTo(t); true
                    }
                    event.key == Key.I -> {
                        session?.clips?.find { it.id == selectedClip }?.let { clip ->
                            val delta = playheadMs - clip.startMs
                            if (delta > 0) applySession(engine.apply(JSONObject()
                                .put("type", "trim").put("clip", clip.id)
                                .put("newSourceIn", clip.sourceInMs + delta)
                                .put("newDuration", clip.durationMs - delta).toString()))
                        }
                        true
                    }
                    event.key == Key.O -> {
                        session?.clips?.find { it.id == selectedClip }?.let { clip ->
                            val dur = playheadMs - clip.startMs
                            if (dur > 0) applySession(engine.apply(JSONObject()
                                .put("type", "trim").put("clip", clip.id)
                                .put("newSourceIn", clip.sourceInMs)
                                .put("newDuration", dur).toString()))
                        }
                        true
                    }
                    else -> false
                }
            }
    ) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // Media bin
            Column(Modifier.width(210.dp).fillMaxHeight().background(Panel).padding(12.dp)) {
                Text("Media", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(
                    if (engine.isNative) "Rust core: libvitra_core.so loaded"
                    else "Rust core: NOT loaded (Kotlin mirror)",
                    color = if (engine.isNative) Accent else Color(0xFFFFC46B), fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { importLauncher.launch(arrayOf("video/*")) }) {
                    Text("Import video")
                }
                if (status.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(status, color = Color(0xFFFFC46B), fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(media) { item ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(Panel2).padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (item.thumb != null) {
                                Image(item.thumb.asImageBitmap(), null,
                                    Modifier.size(width = 52.dp, height = 32.dp)
                                        .clip(RoundedCornerShape(6.dp)),
                                    contentScale = ContentScale.Crop)
                            } else {
                                Box(Modifier.size(width = 52.dp, height = 32.dp)
                                    .clip(RoundedCornerShape(6.dp)).background(Color(0xFF2E6BFF)))
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, color = Ink, fontSize = 12.sp, maxLines = 1)
                                Text(if (item.durationMs > 0) fmtMs(item.durationMs) else "⚠ duration unknown",
                                    color = if (item.durationMs > 0) Muted else Color(0xFFFFC46B), fontSize = 11.sp)
                            }
                            Text("+", color = Accent, fontSize = 20.sp,
                                modifier = Modifier.clickable {
                                    scope.launch {
                                        var dur = item.durationMs
                                        if (dur <= 0) {
                                            status = "Probing duration of ${item.name}…"
                                            dur = probeDuration(context, Uri.parse(item.uri))
                                            if (dur > 0) {
                                                media = media.map {
                                                    if (it.uri == item.uri)
                                                        it.copy(durationMs = dur) else it
                                                }
                                            }
                                        }
                                        if (dur <= 0) {
                                            status = "Cannot add ${item.name}: " +
                                                "duration could not be read from this file. " +
                                                "Try re-importing it or a different copy."
                                            Toast.makeText(context, status,
                                                Toast.LENGTH_LONG).show()
                                            return@launch
                                        }
                                        val start = session?.durationMs ?: 0
                                        val cmd = JSONObject().put("type", "add").put("track", 1)
                                            .put("clipData", JSONObject()
                                                .put("id", nextClipId++)
                                                .put("sourceUri", item.uri)
                                                .put("start", start)
                                                .put("sourceIn", 0)
                                                .put("duration", dur))
                                        if (applySession(engine.apply(cmd.toString()))) {
                                            status = "Added ${item.name} to timeline"
                                        }
                                    }
                                }.padding(4.dp))
                        }
                    }
                }
                if (media.isEmpty()) Text("Import a device video to begin.", color = Muted, fontSize = 12.sp)
            }

            // Preview (Media3 surface)
            Box(Modifier.weight(1f).fillMaxHeight().padding(10.dp)
                .clip(RoundedCornerShape(18.dp)).background(Color.Black)) {
                AndroidView(
                    factory = { ctx -> SurfaceView(ctx).also { backend.attach(it) } },
                    modifier = Modifier.fillMaxSize(),
                )
                if ((s?.segments?.isEmpty() != false)) {
                    Text("Vitra — import video, tap + to add to timeline",
                        color = Muted, modifier = Modifier.align(Alignment.Center))
                }
                // Transport
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("⏮", color = Ink, modifier = Modifier.clickable {
                        backend.seekTo(0); playheadMs = 0
                    })
                    Text(if (playing) "❚❚" else "▶", color = Ink, fontSize = 20.sp,
                        modifier = Modifier.clickable {
                            if (playing) backend.pause() else backend.play()
                            playing = !playing
                        })
                    Text(
                        "${fmtMs(playheadMs)} / ${fmtMs(s?.durationMs ?: 0)}",
                        color = Ink, fontSize = 13.sp,
                    )
                }
            }

            // Inspector / edit ops
            Column(Modifier.width(220.dp).fillMaxHeight().background(Panel).padding(14.dp)) {
                Text("Edit", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text("Revision ${s?.revision ?: 0} · saved ${s?.persistedRevision ?: 0}", color = Muted, fontSize = 12.sp)
                Text("Playback gen ${s?.playbackGeneration ?: 0}", color = Muted, fontSize = 12.sp)
                // Diagnostics (refreshes via diagTick)
                val thermal = remember(diagTick) {
                    val pm = context.getSystemService(PowerManager::class.java)
                    when (pm?.currentThermalStatus) {
                        PowerManager.THERMAL_STATUS_NONE -> "none"
                        PowerManager.THERMAL_STATUS_LIGHT -> "light"
                        PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
                        PowerManager.THERMAL_STATUS_SEVERE -> "severe"
                        PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
                        PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
                        PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
                        else -> "unknown"
                    }
                }
                val refresh = remember(diagTick) {
                    @Suppress("DEPRECATION")
                    (context as? Activity)?.windowManager?.defaultDisplay?.refreshRate ?: 0f
                }
                Text("— Diagnostics —", color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("Backend: ${backend.backendName}", color = Muted, fontSize = 11.sp)
                Text("Decoder: ${backend.decoderName ?: "—"}", color = Muted, fontSize = 11.sp)
                Text("Video FPS: ${backend.videoFps} · dropped ${backend.droppedFrames}", color = Muted, fontSize = 11.sp)
                Text("A/V sync: single Media3 clock", color = Muted, fontSize = 11.sp)
                Text("Seek latency: ${backend.lastSeekLatencyMs} ms", color = Muted, fontSize = 11.sp)
                Text(lastProbeReport.value, color = Muted, fontSize = 10.sp)
                Text("Thermal: $thermal · Display: ${"%.0f".format(refresh)} Hz", color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))
                val sel = s?.clips?.find { it.id == selectedClip }
                Text(sel?.let { "Clip ${it.id} · ${fmtMs(it.durationMs)}" } ?: "No clip selected",
                    color = Ink, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                EditButton("Split at playhead") {
                    val id = selectedClip ?: s?.segments
                        ?.find { playheadMs >= it.timelineStartMs && playheadMs < it.timelineEndMs }
                        ?.clipId
                    if (id != null) {
                        applySession(engine.apply(
                            JSONObject().put("type", "split").put("clip", id)
                                .put("at", playheadMs).toString()))
                    }
                }
                EditButton("Trim start +1s") {
                    sel?.let {
                        applySession(engine.apply(JSONObject().put("type", "trim")
                            .put("clip", it.id).put("newSourceIn", it.sourceInMs + 1000)
                            .put("newDuration", it.durationMs - 1000).toString()))
                    }
                }
                EditButton("Trim end −1s") {
                    sel?.let {
                        applySession(engine.apply(JSONObject().put("type", "trim")
                            .put("clip", it.id).put("newSourceIn", it.sourceInMs)
                            .put("newDuration", it.durationMs - 1000).toString()))
                    }
                }
                EditButton("Delete clip") {
                    sel?.let {
                        applySession(engine.apply(JSONObject().put("type", "remove")
                            .put("clip", it.id).toString()))
                        selectedClip = null
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { applySession(engine.undo()) }) { Text("Undo") }
                    Button(onClick = { applySession(engine.redo()) }) { Text("Redo") }
                }
                Spacer(Modifier.weight(1f))
                Text(status, color = Muted, fontSize = 12.sp)
            }
        }

        // Timeline
        Column(Modifier.fillMaxWidth().height(172.dp).background(Color(0xFF0E1119))
            .padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Timeline", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.width(12.dp))
                Text("V1 · ${s?.clips?.size ?: 0} clips · ${fmtMs(s?.durationMs ?: 0)}",
                    color = Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
            // Tap-to-seek + drag scrub on ruler AND track. One custom
            // gesture: seek on finger-down (tap), follow while dragging,
            // exact seek on release. Previously the track had no tap
            // handler at all (clips only selected), so taps did nothing /
            // the slider target was overwritten by the playback loop.
            val totalMs = (s?.durationMs ?: 0L).coerceAtLeast(1L)
            fun Modifier.timelineSeek(): Modifier = pointerInput(totalMs, s?.revision) {
                fun xToMs(x: Float): Long =
                    ((x / size.width.coerceAtLeast(1)) * totalMs).toLong()
                        .coerceIn(0L, (totalMs - 1).coerceAtLeast(0L))
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    scrubbing = true
                    val downMs = xToMs(down.position.x)
                    selectedClip = s?.clips
                        ?.find { downMs >= it.startMs && downMs < it.startMs + it.durationMs }
                        ?.id ?: selectedClip
                    seekToTimeline(downMs)
                    var lastMs = downMs
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        change.consume()
                        lastMs = xToMs(change.position.x)
                        playheadMs = lastMs
                        scrubTargetMs = lastMs
                    }
                    scrubbing = false
                    seekToTimeline(lastMs) // exact seek on release
                }
            }
            // Ruler (tick every 10% of timeline)
            BoxWithConstraints(Modifier.fillMaxWidth().height(18.dp).timelineSeek()) {
                val trackW = maxWidth
                for (i in 0..10) {
                    Box(Modifier.fillMaxHeight().width(1.dp)
                        .offset(x = trackW * (i / 10f))
                        .background(Muted.copy(alpha = 0.5f)))
                }
                Box(Modifier.fillMaxHeight().width(2.dp)
                    .offset(x = trackW * (playheadMs.toFloat() / totalMs))
                    .background(Accent))
            }
            BoxWithConstraints(Modifier.fillMaxWidth().height(52.dp).timelineSeek()) {
                val total = totalMs
                val trackW = maxWidth
                s?.clips?.forEach { clip ->
                    Box(
                        Modifier.fillMaxHeight()
                            .width(trackW * (clip.durationMs.toFloat() / total))
                            .offset(x = trackW * (clip.startMs.toFloat() / total))
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF2E6BFF))
                            .border(if (clip.id == selectedClip) 2.dp else 0.dp,
                                Color.White, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(clip.sourceUri.substringAfterLast('/'), color = Color.White,
                            fontSize = 11.sp, maxLines = 1)
                    }
                }
                // Playhead
                Box(Modifier.fillMaxHeight().width(2.dp)
                    .offset(x = trackW * (playheadMs.toFloat() / total))
                    .background(Accent))
            }
            // Two-stage scrub: instant playhead/timecode while dragging,
            // decoder seek committed on release (latest-request-wins).
            Slider(
                value = if ((s?.durationMs ?: 0) > 0)
                    playheadMs.toFloat() / (s!!.durationMs) else 0f,
                onValueChange = { f ->
                    scrubbing = true
                    scrubTargetMs = (f * (s?.durationMs ?: 0)).toLong()
                    playheadMs = scrubTargetMs
                },
                onValueChangeFinished = {
                    scrubbing = false
                    // Seek the stored target, not playheadMs (playback loop
                    // may have overwritten it while playing).
                    seekToTimeline(scrubTargetMs)
                },
                modifier = Modifier.fillMaxWidth().height(28.dp),
            )
            if (scrubbing) Text("Scrub ${fmtMs(playheadMs)}", color = Accent, fontSize = 11.sp)
        }
    }
}

@Composable
private fun EditButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, fontSize = 13.sp)
    }
}

private fun fmtMs(ms: Long): String {
    val totalSec = ms / 1000
    return "%02d:%02d.%d".format(totalSec / 60, totalSec % 60, (ms % 1000) / 100)
}

private suspend fun probeMedia(context: android.content.Context, uri: Uri): MediaUi =
    withContext(Dispatchers.IO) {
        var name = uri.lastPathSegment ?: "video"
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) name = cursor.getString(idx) ?: name
            }
        } catch (t: Throwable) { /* name fallback only */ }
        val duration = probeDuration(context, uri)
        MediaUi(uri.toString(), name, duration, extractThumb(context, uri))
    }

/**
 * Robust duration probing. Some providers/containers make
 * MediaMetadataRetriever return null/0 (seen on Pad 3: imported clip
 * showed 00:00.0 and add-to-timeline silently failed because the engine
 * rejects zero-duration clips; v0.1.1 fallbacks still failed for one file).
 * Methods: retriever, MediaExtractor, MediaStore column, pure MP4/MOV
 * mvhd/mdhd/tkhd box parser, and ExoPlayer prepare — whose duration is
 * trusted above all when it can prepare. Every method's result is recorded
 * in [lastProbeReport] for the Diagnostics panel.
 */
private suspend fun probeDuration(context: android.content.Context, uri: Uri): Long {
    val results = linkedMapOf<String, String>()
    val mime = try { context.contentResolver.getType(uri) } catch (t: Throwable) { null }
    var best = 0L
    fun record(name: String, value: Long?, error: Throwable? = null) {
        results[name] = when {
            error != null -> "err:${error.javaClass.simpleName}"
            value != null && value > 0 -> "${value}ms"
            else -> "0"
        }
        if (value != null && value > best) best = value
    }
    withContext(Dispatchers.IO) {
        // 1) MediaMetadataRetriever (context + file-descriptor variants).
        try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                record("retriever", r.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull())
            } finally { try { r.release() } catch (t: Throwable) {} }
        } catch (t: Throwable) { record("retriever", null, t) }
        if (best <= 0) try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(pfd.fileDescriptor)
                    record("retrieverFd", r.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull())
                } finally { try { r.release() } catch (t: Throwable) {} }
            } ?: record("retrieverFd", null)
        } catch (t: Throwable) { record("retrieverFd", null, t) }
        // 2) MediaExtractor track formats (KEY_DURATION is microseconds).
        // Try the URI form, then the raw file-descriptor form — some SAF
        // providers grant a readable FD while URI-based opens fail.
        try {
            val ex = MediaExtractor()
            try {
                try {
                    ex.setDataSource(context, uri, null)
                } catch (t: Throwable) {
                    val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                        ?: throw t
                    pfd.use { ex.setDataSource(it.fileDescriptor) }
                }
                var v = 0L
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    if (f.containsKey(MediaFormat.KEY_DURATION)) {
                        v = maxOf(v, f.getLong(MediaFormat.KEY_DURATION) / 1000)
                    }
                }
                record("extractor", v)
            } finally { try { ex.release() } catch (t: Throwable) {} }
        } catch (t: Throwable) { record("extractor", null, t) }
        // 3) MediaStore duration column (when the provider exposes it).
        try {
            var v = 0L
            context.contentResolver.query(
                uri, arrayOf(MediaStore.Video.Media.DURATION), null, null, null
            )?.use { c -> if (c.moveToFirst() && !c.isNull(0)) v = c.getLong(0) }
            record("mediastore", v)
        } catch (t: Throwable) { record("mediastore", null, t) }
        // 4) Pure MP4/MOV box parser (mvhd/mdhd/tkhd) over the raw stream.
        try {
            record("box", probeMp4BoxDuration(context, uri))
        } catch (t: Throwable) { record("box", null, t) }
    }
    // 5) ExoPlayer prepare on the main thread. If it can prepare, trust its
    // duration over every other method (it is what playback will see).
    val exo = withTimeoutOrNull(8000) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val player = ExoPlayer.Builder(context).build()
                var done = false
                fun finish(d: Long) {
                    if (!done) {
                        done = true
                        try { player.release() } catch (t: Throwable) {}
                        if (cont.isActive) cont.resume(d)
                    }
                }
                fun check() {
                    val d = player.duration
                    if (d > 0) finish(d)
                    else if (player.playbackState == Player.STATE_ENDED) finish(0L)
                }
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) check()
                        else if (state == Player.STATE_ENDED) finish(0L)
                    }
                    override fun onTimelineChanged(
                        timeline: androidx.media3.common.Timeline, reason: Int
                    ) { check() }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        finish(0L)
                    }
                })
                cont.invokeOnCancellation {
                    try { player.release() } catch (t: Throwable) {}
                }
                try {
                    player.setMediaItem(MediaItem.fromUri(uri))
                    player.prepare()
                } catch (t: Throwable) { finish(0L) }
            }
        }
    }
    record("exo", exo)
    val chosen = if (exo != null && exo > 0) exo else best
    val persisted = try {
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    } catch (t: Throwable) { false }
    lastProbeReport.value = "probe mime=${mime ?: "?"} persisted=$persisted " +
        results.entries.joinToString(" ") { "${it.key}=${it.value}" } +
        " → ${chosen}ms"
    return chosen
}

/**
 * Minimal ISO-BMFF (MP4/MOV) duration parser: walks top-level boxes via a
 * seekable file descriptor (moov may sit at the end of multi-GB files, so
 * never reads media data), then mvhd + trak/mdia/mdhd + trak/tkhd.
 * Returns duration in ms, or 0 if not a parseable MP4/MOV.
 */
private fun probeMp4BoxDuration(context: android.content.Context, uri: Uri): Long {
    val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return 0L
    pfd.use {
        val channel = java.io.FileInputStream(it.fileDescriptor).channel
        val fileSize = try { it.statSize } catch (t: Throwable) { -1L }
        if (fileSize <= 0) return 0L

        fun readAt(pos: Long, len: Int): ByteArray? {
            if (pos < 0 || pos + len > fileSize) return null
            val buf = java.nio.ByteBuffer.allocate(len)
            var read = 0
            while (read < len) {
                val n = channel.read(buf, pos + read)
                if (n <= 0) return null
                read += n
            }
            return buf.array()
        }
        fun u32(b: ByteArray, off: Int): Long =
            ((b[off].toLong() and 0xFF) shl 24) or ((b[off + 1].toLong() and 0xFF) shl 16) or
                ((b[off + 2].toLong() and 0xFF) shl 8) or (b[off + 3].toLong() and 0xFF)
        fun u64(b: ByteArray, off: Int): Long = (u32(b, off) shl 32) or u32(b, off + 4)

        // Iterate child boxes in [start, end); callback(type, contentStart, contentEnd).
        fun eachBox(start: Long, end: Long, cb: (String, Long, Long) -> Unit) {
            var pos = start
            while (pos + 8 <= end) {
                val header = readAt(pos, 16) ?: return
                var size = u32(header, 0)
                val type = String(header, 4, 4, Charsets.US_ASCII)
                var headerLen = 8L
                if (size == 1L) { size = u64(header, 8); headerLen = 16 }
                else if (size == 0L) size = end - pos
                if (size < headerLen || pos + size > end) return
                cb(type, pos + headerLen, pos + size)
                pos += size
            }
        }
        // mvhd/mdhd share layout: version(1)+flags(3), then v1: ctime8 mtime8
        // timescale4 duration8; v0: ctime4 mtime4 timescale4 duration4.
        fun timescaleDuration(contentStart: Long, contentEnd: Long): Pair<Long, Long>? {
            val len = minOf(32L, contentEnd - contentStart).toInt()
            if (len < 20) return null
            val b = readAt(contentStart, len) ?: return null
            return if (b[0].toInt() == 1) {
                if (len < 32) null else u32(b, 20) to u64(b, 24)
            } else {
                u32(b, 12) to u32(b, 16)
            }
        }

        var movieTimescale = 0L
        var bestMs = 0L
        val tkhdDurations = mutableListOf<Long>() // in movie timescale units
        eachBox(0, fileSize) { type, cs, ce ->
            if (type != "moov") return@eachBox
            eachBox(cs, ce) { child, ccs, cce ->
                when (child) {
                    "mvhd" -> timescaleDuration(ccs, cce)?.let { (ts, dur) ->
                        movieTimescale = ts
                        if (ts > 0) bestMs = maxOf(bestMs, dur * 1000 / ts)
                    }
                    "trak" -> eachBox(ccs, cce) { tChild, tcs, tce ->
                        when (tChild) {
                            "tkhd" -> {
                                val len = minOf(32L, tce - tcs).toInt()
                                val b = if (len >= 24) readAt(tcs, len) else null
                                if (b != null) {
                                    tkhdDurations += if (b[0].toInt() == 1 && len >= 32)
                                        u64(b, 24) else u32(b, 20)
                                }
                            }
                            "mdia" -> eachBox(tcs, tce) { mChild, mcs, mce ->
                                if (mChild == "mdhd") {
                                    timescaleDuration(mcs, mce)?.let { (ts, dur) ->
                                        if (ts > 0) bestMs = maxOf(bestMs, dur * 1000 / ts)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (movieTimescale > 0) {
            for (d in tkhdDurations) bestMs = maxOf(bestMs, d * 1000 / movieTimescale)
        }
        return bestMs
    }
}

private suspend fun extractThumb(context: android.content.Context, uri: Uri): Bitmap? =
    withContext(Dispatchers.IO) {
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            val bmp = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            retriever.release()
            bmp
        } catch (t: Throwable) {
            null
        }
    }
