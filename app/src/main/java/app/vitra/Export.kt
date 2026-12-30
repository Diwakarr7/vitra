package app.vitra

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File

/**
 * Timeline export via Media3 Transformer Composition.
 *
 * Sequences are built per track in z-order (V2 over V1, A1 audio mixed):
 * gaps become EditedMediaItemSequence gaps, clips are clipped to their
 * source in/out. Output goes to a temp file first and is only published to
 * Movies/Vitra via MediaStore on success, so a failed/cancelled export never
 * leaves a broken file in the gallery.
 *
 * Known limits (honest): overlapping clips on the SAME track are
 * sequentialized by the sequence; preview flattens topmost-wins and skips
 * gaps, export preserves gaps.
 */
class Exporter(private val context: Context) {
    private var transformer: Transformer? = null
    private var tempFile: File? = null
    private val progressHolder = ProgressHolder()

    var isRunning: Boolean = false
        private set

    /** 0..100, or -1 when unknown. */
    fun progressPercent(): Int {
        val t = transformer ?: return -1
        return try {
            val state = t.getProgress(progressHolder)
            if (state == Transformer.PROGRESS_STATE_AVAILABLE) progressHolder.progress else -1
        } catch (e: Throwable) {
            -1
        }
    }

    fun start(
        session: SessionUi,
        onProgress: (String) -> Unit,
        onDone: (Boolean, String) -> Unit,
    ) {
        if (isRunning) {
            onDone(false, "Export already running")
            return
        }
        if (session.clips.isEmpty()) {
            onDone(false, "Nothing to export — timeline is empty")
            return
        }
        val composition = try {
            buildComposition(session)
        } catch (t: Throwable) {
            onDone(false, "Export setup failed: ${t.javaClass.simpleName}: ${t.message}")
            return
        }
        val out = File(context.cacheDir, "vitra-export-${System.currentTimeMillis()}.mp4")
        tempFile = out
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                isRunning = false
                try {
                    val uri = publishToMovies(out)
                    out.delete()
                    onDone(true, "Exported to Movies/Vitra ($uri)")
                } catch (t: Throwable) {
                    onDone(false, "Export finished but saving to Movies/Vitra failed: " +
                        "${t.javaClass.simpleName}: ${t.message}. File kept at ${out.absolutePath}")
                }
            }

            override fun onError(
                composition: Composition,
                result: ExportResult,
                exception: ExportException,
            ) {
                isRunning = false
                out.delete()
                onDone(false, "Export failed: ${exception.errorCodeName} — ${exception.message}")
            }
        }
        try {
            val t = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(listener)
                .build()
            transformer = t
            isRunning = true
            onProgress("Exporting… 0%")
            t.start(composition, out.absolutePath)
        } catch (t: Throwable) {
            isRunning = false
            out.delete()
            onDone(false, "Export could not start: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    fun cancel(onDone: (Boolean, String) -> Unit) {
        if (!isRunning) return
        try {
            transformer?.cancel()
        } catch (t: Throwable) { /* already finished */ }
        isRunning = false
        tempFile?.delete()
        onDone(false, "Export cancelled")
    }

    private fun buildComposition(session: SessionUi): Composition {
        // Z-order: V2 (3) over V1 (1); A1 (2) audio-only sequence mixed in.
        val sequences = mutableListOf<EditedMediaItemSequence>()
        for (trackId in listOf(3L, 1L, 2L)) {
            val clips = session.clips.filter { it.trackId == trackId }
                .sortedBy { it.startMs }
            if (clips.isEmpty()) continue
            val builder = EditedMediaItemSequence.Builder()
            var cursorMs = 0L
            for (clip in clips) {
                if (clip.startMs > cursorMs) {
                    builder.addGap((clip.startMs - cursorMs) * 1000)
                    cursorMs = clip.startMs
                }
                val mediaItem = MediaItem.Builder()
                    .setUri(Uri.parse(clip.sourceUri))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.sourceInMs)
                            .setEndPositionMs(clip.sourceInMs + clip.durationMs)
                            .build()
                    )
                    .build()
                builder.addItem(
                    EditedMediaItem.Builder(mediaItem)
                        .setRemoveVideo(trackId == 2L)
                        .build()
                )
                cursorMs = maxOf(cursorMs, clip.startMs + clip.durationMs)
            }
            sequences += builder.build()
        }
        check(sequences.isNotEmpty()) { "no clips on V2/V1/A1" }
        return Composition.Builder(sequences).build()
    }

    private fun publishToMovies(file: File): Uri {
        val name = "vitra-${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MOVIES + "/Vitra")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("MediaStore insert returned null")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: error("could not open MediaStore output stream")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (t: Throwable) {
            try { resolver.delete(uri, null, null) } catch (e: Throwable) { /* best effort */ }
            throw t
        }
        return uri
    }
}
