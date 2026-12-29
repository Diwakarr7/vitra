package app.vitra

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * Liquid Editor — glass UI prototype.
 *
 * Glass here is a local Compose implementation (recorded backdrop + blur +
 * tint + rim highlight) standing in for LiquidDroid, whose code is not built
 * in this prototype pending explicit approval. The [GlassSurface] API is the
 * seam where LiquidDroid's LiquidGlassHost / LiquidButton / LiquidSegments /
 * LiquidSlider drop in later. See README.md.
 */

private val Bg = Color(0xFF0B0D12)
private val Panel = Color(0xFF141822)
private val Panel2 = Color(0xFF1B2130)
private val Ink = Color(0xFFF2F5FA)
private val Muted = Color(0xFF9AA6BA)
private val Accent = Color(0xFF6EE7FF)
private val Accent2 = Color(0xFFFF7AC6)
private val Amber = Color(0xFFFFC46B)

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

private val Workspaces = listOf("Edit", "Colour", "Motion", "Audio", "Deliver")
private val Tools = listOf("Select", "Blade", "Trim", "Text", "Mask", "Track", "Speed", "FX")

@Composable
private fun EditorScreen() {
    var workspace by remember { mutableIntStateOf(0) }
    var tool by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(0.32f) }
    var selectedClip by remember { mutableIntStateOf(1) }

    LaunchedEffect(playing) {
        while (playing) {
            delay(50)
            progress = (progress + 0.0016f) % 1f
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            MediaBin()
            PreviewPane(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                workspace = workspace,
                onWorkspace = { workspace = it },
                tool = tool,
                onTool = { tool = it },
                playing = playing,
                onPlayPause = { playing = !playing },
                progress = progress,
            )
            Inspector(workspace = workspace)
        }
        Timeline(
            progress = progress,
            selectedClip = selectedClip,
            onSelectClip = { selectedClip = it },
            onSeek = { progress = it },
        )
    }
}

/** Animated placeholder "video scene" so glass refraction/blur is visible. */
@Composable
private fun PreviewScene(t: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color(0xFF101A33))) {
        val w = size.width; val h = size.height
        drawRect(Brush.linearGradient(
            listOf(Color(0xFF1B2A6B), Color(0xFF0E5E8C), Color(0xFF123B2A)),
            Offset(0f, 0f), Offset(w, h)))
        // sun / glow orb drifting
        val cx = w * (0.68f + 0.05f * sin(t * 2 * PI).toFloat())
        val cy = h * 0.30f
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE3A3), Color.Transparent), Offset(cx, cy), w * 0.28f),
            w * 0.28f, Offset(cx, cy))
        drawCircle(Color(0xFFFFF3D6), w * 0.045f, Offset(cx, cy))
        // layered waves
        val cols = listOf(Color(0xFF2E6BFF), Color(0xFF00C2A8), Color(0xFFFF7AC6), Color(0xFF7C4DFF))
        cols.forEachIndexed { i, c ->
            val base = h * (0.52f + i * 0.11f)
            val amp = h * 0.05f
            val phase = t * 2 * PI + i * 1.3
            val p = Path().apply {
                moveTo(0f, h)
                var x = 0f
                while (x <= w) {
                    lineTo(x, base + amp * sin(phase + x / w * 4.2).toFloat())
                    x += w / 60f
                }
                lineTo(w, h); close()
            }
            drawPath(p, c.copy(alpha = 0.55f))
            drawPath(p, Color.White.copy(alpha = 0.25f), style = Stroke(1.5f))
        }
        // subject silhouette block (stands in for a tracked subject)
        val sx = w * (0.30f + 0.10f * progress01(t))
        drawRoundRect(Color(0xFF0A0F1E).copy(alpha = 0.85f), Offset(sx, h * 0.34f),
            androidx.compose.ui.geometry.Size(w * 0.10f, h * 0.34f),
            androidx.compose.ui.geometry.CornerRadius(18f, 18f))
        drawCircle(Color(0xFFF2C9A0), w * 0.028f, Offset(sx + w * 0.05f, h * 0.30f))
    }
}

private fun progress01(t: Float) = (sin(t * 2 * PI).toFloat() * 0.5f + 0.5f)

@Composable
private fun PreviewPane(
    modifier: Modifier,
    workspace: Int, onWorkspace: (Int) -> Unit,
    tool: Int, onTool: (Int) -> Unit,
    playing: Boolean, onPlayPause: () -> Unit,
    progress: Float,
) {
    val transition = rememberInfiniteTransition(label = "scene")
    val t by transition.animateFloat(0f, 1f,
        infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val sharp = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer().apply {
        // Glass tiers: blur Android 12+ (API 31); solid/frosted fallback below (minSdk 29).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            renderEffect = BlurEffect(28f, 28f, TileMode.Clamp)
        }
    }

    Box(modifier.padding(10.dp).clip(RoundedCornerShape(18.dp))) {
        // Backdrop: record scene sharp + blurred for glass sampling.
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()
                .drawWithContent {
                    sharp.record { this@drawWithContent.drawContent() }
                    blurred.record { this@drawWithContent.drawContent() }
                    drawLayer(sharp)
                }) {
                PreviewScene(t, Modifier.fillMaxSize())
            }
        }

        // Glass workspace switcher (top centre)
        GlassSurface(blurred, Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
            RoundedCornerShape(999.dp)) {
            Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Workspaces.forEachIndexed { i, label ->
                    val sel = i == workspace
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(if (sel) Color.White.copy(alpha = 0.28f) else Color.Transparent)
                            .clickable { onWorkspace(i) }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(label, color = Ink, fontSize = 14.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
        }

        // Glass floating tool dock (left)
        GlassSurface(blurred, Modifier.align(Alignment.CenterStart).padding(start = 14.dp),
            RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Tools.forEachIndexed { i, label ->
                    val sel = i == tool
                    Box(
                        Modifier.size(width = 64.dp, height = 40.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (sel) Accent.copy(alpha = 0.35f) else Color.Transparent)
                            .clickable { onTool(i) },
                        contentAlignment = Alignment.Center
                    ) { Text(label, color = Ink, fontSize = 12.sp) }
                }
            }
        }

        // Safe-frame / timecode chip (top right, glass)
        GlassSurface(blurred, Modifier.align(Alignment.TopEnd).padding(14.dp), RoundedCornerShape(999.dp)) {
            Text("4K60 · " + timecode(progress), color = Ink, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        }

        // Glass transport bar (bottom centre)
        GlassSurface(blurred, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            RoundedCornerShape(999.dp)) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TransportBtn("⏮") {}
                Box(
                    Modifier.size(52.dp).clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.30f))
                        .clickable { onPlayPause() },
                    contentAlignment = Alignment.Center
                ) { Text(if (playing) "❚❚" else "▶", color = Ink, fontSize = 18.sp) }
                TransportBtn("⏭") {}
                Spacer(Modifier.width(6.dp))
                Text(timecode(progress) + " / 00:01:12:00", color = Ink, fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
                TransportBtn("⛶") {}
            }
        }
    }
}

@Composable
private fun TransportBtn(glyph: String, onClick: () -> Unit) {
    Box(Modifier.size(42.dp).clip(CircleShape).clickable { onClick() },
        contentAlignment = Alignment.Center) {
        Text(glyph, color = Ink, fontSize = 16.sp)
    }
}

private fun timecode(p: Float): String {
    val totalFrames = (p * 72 * 30).toInt()
    val f = totalFrames % 30; val s = (totalFrames / 30) % 60; val m = totalFrames / 1800
    return "00:%02d:%02d:%02d".format(m, s, f)
}

/**
 * Local glass stand-in: samples the recorded (blurred) backdrop aligned to
 * this surface's position, adds tint, rim highlight and soft shadow.
 * Swap point for LiquidDroid's LiquidGlassHost-backed controls.
 */
@Composable
private fun GlassSurface(
    backdrop: GraphicsLayer,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape,
    content: @Composable () -> Unit,
) {
    var pos by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .onGloballyPositioned { pos = it.positionInParent() }
            .clip(shape)
            .border(1.dp, Color.White.copy(alpha = 0.35f), shape)
            .drawWithContent {
                val r = 28.dp.toPx()
                val path = Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(
                        0f, 0f, size.width, size.height,
                        androidx.compose.ui.geometry.CornerRadius(r, r)))
                }
                clipPath(path) {
                    // blurred backdrop, aligned to parent coordinates
                    translate(-pos.x, -pos.y) { drawLayer(backdrop) }
                    drawRect(Color.White.copy(alpha = 0.14f))
                    drawRect(Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.22f), Color.Transparent,
                            Color.Black.copy(alpha = 0.10f))))
                }
                drawContent()
            }
    ) { content() }
}

@Composable
private fun MediaBin() {
    val items = listOf("A_roll_4K.mp4", "Drone_beach.mov", "Interview.wav", "Logo_anim", "LUT_Teal.cube", "Broll_city.mp4")
    val hues = listOf(Color(0xFF2E6BFF), Color(0xFF00C2A8), Color(0xFFFFC46B),
        Color(0xFFFF7AC6), Color(0xFF7C4DFF), Color(0xFF00A8E8))
    var sel by remember { mutableIntStateOf(0) }
    Column(Modifier.width(190.dp).fillMaxHeight().background(Panel).padding(12.dp)) {
        Text("Media", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Text("Project · Untitled film", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        items.forEachIndexed { i, name ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (i == sel) Panel2 else Color.Transparent)
                    .clickable { sel = i }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(width = 44.dp, height = 28.dp).clip(RoundedCornerShape(6.dp))
                    .background(Brush.linearGradient(listOf(hues[i], hues[i].copy(alpha = 0.4f)))))
                Spacer(Modifier.width(8.dp))
                Text(name, color = if (i == sel) Ink else Muted, fontSize = 12.sp, maxLines = 1)
            }
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.weight(1f))
        Text("SSD · 412 GB free", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun Inspector(workspace: Int) {
    var exposure by remember { mutableFloatStateOf(0.55f) }
    var saturation by remember { mutableFloatStateOf(0.65f) }
    var volume by remember { mutableFloatStateOf(0.8f) }
    var tracking by remember { mutableStateOf(true) }
    var proxy by remember { mutableStateOf(true) }
    Column(Modifier.width(250.dp).fillMaxHeight().background(Panel).padding(14.dp)) {
        Text(Workspaces[workspace] + " inspector", color = Ink,
            fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Spacer(Modifier.height(2.dp))
        Text("Clip · A_roll_4K.mp4", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(16.dp))
        InspectorSlider("Exposure", exposure) { exposure = it }
        InspectorSlider("Saturation", saturation) { saturation = it }
        InspectorSlider("Volume", volume) { volume = it }
        Spacer(Modifier.height(8.dp))
        InspectorToggle("Subject tracking", tracking) { tracking = it }
        InspectorToggle("Proxy playback", proxy) { proxy = it }
        Spacer(Modifier.height(16.dp))
        // Mini scopes (solid, colour-accurate)
        Text("Scopes", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(84.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF0A0E16))) {
            val cols = listOf(Color.Red, Color.Green, Color.Blue)
            cols.forEachIndexed { i, c ->
                val p = Path()
                var x = 0f
                while (x <= size.width) {
                    val y = size.height * (0.75f - 0.45f *
                        kotlin.math.exp(-((x / size.width - 0.3f - i * 0.2f).let { it * it } / 0.02f)).toFloat())
                    if (x == 0f) p.moveTo(x, size.height) else p.lineTo(x, y)
                    x += 4f
                }
                p.lineTo(size.width, size.height); p.close()
                drawPath(p, c.copy(alpha = 0.35f))
            }
        }
        Spacer(Modifier.weight(1f))
        Text("Glass floats over preview.\nTimeline + scopes stay solid.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun InspectorSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted, fontSize = 13.sp)
        Text("${(value * 100).toInt()}", color = Ink, fontSize = 13.sp)
    }
    Slider(value, onChange, colors = SliderDefaults.colors(
        thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Panel2))
}

@Composable
private fun InspectorToggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Muted, fontSize = 13.sp)
        Switch(value, onChange, colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = Accent.copy(alpha = 0.7f)))
    }
}

private data class Clip(val label: String, val start: Float, val width: Float, val color: Color)

@Composable
private fun Timeline(progress: Float, selectedClip: Int, onSelectClip: (Int) -> Unit, onSeek: (Float) -> Unit) {
    val v2 = listOf(Clip("Title_anim", 0.18f, 0.22f, Accent2), Clip("Logo", 0.62f, 0.14f, Amber))
    val v1 = listOf(
        Clip("A_roll_4K", 0.02f, 0.30f, Color(0xFF2E6BFF)),
        Clip("Drone_beach", 0.33f, 0.28f, Color(0xFF00A8E8)),
        Clip("Broll_city", 0.62f, 0.34f, Color(0xFF7C4DFF)))
    Column(Modifier.fillMaxWidth().height(196.dp).background(Color(0xFF0E1119)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Timeline", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.width(12.dp))
            Text("V2 · V1 · A1    3840×2160 · 30fps", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text("Snap  ·  Ripple  ·  Linked", color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TrackRow("V2", v2, selectedClip + 10) { onSelectClip(it - 10) }
                TrackRow("V1", v1, selectedClip) { onSelectClip(it) }
                AudioTrack()
            }
            // Playhead
            Box(Modifier.fillMaxHeight().fillMaxWidth()) {
                Canvas(Modifier.fillMaxSize()) {
                    val x = size.width * progress
                    drawLine(Accent, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.5f)
                    drawCircle(Accent, 6f, Offset(x, 4f))
                }
            }
        }
        // Scrub bar
        Slider(progress, onSeek, colors = SliderDefaults.colors(
            thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Panel2),
            modifier = Modifier.fillMaxWidth().height(24.dp))
    }
}

@Composable
private fun TrackRow(name: String, clips: List<Clip>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Muted, fontSize = 12.sp, modifier = Modifier.width(28.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val trackW = maxWidth
            clips.forEachIndexed { i, clip ->
                Box(
                    Modifier.fillMaxHeight()
                        .width(trackW * clip.width)
                        .offset(x = trackW * clip.start)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Brush.horizontalGradient(listOf(clip.color, clip.color.copy(alpha = 0.55f))))
                        .border(if (i == selected) 2.dp else 0.dp,
                            if (i == selected) Color.White else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable { onSelect(i) }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) { Text(clip.label, color = Color.White, fontSize = 12.sp, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun AudioTrack() {
    Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("A1", color = Muted, fontSize = 12.sp, modifier = Modifier.width(28.dp))
        Canvas(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF123B2A))) {
            val bars = 140
            val bw = size.width / bars
            for (i in 0 until bars) {
                val a = (0.25f + 0.65f * kotlin.math.abs(sin(i * 0.7f) * sin(i * 0.13f))).toFloat()
                val h = size.height * a
                drawLine(Color(0xFF3DDC97), Offset(i * bw + bw / 2, (size.height - h) / 2),
                    Offset(i * bw + bw / 2, (size.height + h) / 2), strokeWidth = bw * 0.55f)
            }
        }
    }
}
