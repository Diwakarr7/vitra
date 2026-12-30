package app.vitra

import android.content.Context
import android.net.Uri
import android.view.SurfaceView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.datasource.DefaultDataSource

/**
 * Independent playback backend interface (phase 1: Media3 owns timing and
 * the single playback clock; future MediaCodec+Vulkan backend implements the
 * same contract). The backend consumes immutable PlaybackPlan segments;
 * continuous ranges are merged so a split never recreates the decoder.
 */
interface PlaybackBackend {
    fun attach(surfaceView: SurfaceView)
    fun setPlan(segments: List<SegmentUi>, generation: Long)
    fun play()
    fun pause()
    fun seekTo(timelineMs: Long)
    fun positionMs(): Long
    val isPlaying: Boolean
    val decoderName: String?
    val droppedFrames: Int
    val videoFps: Float
    val lastSeekLatencyMs: Long
    val seekLog: List<String>
    val backendName: String
    fun release()
}

private data class Range(
    val uri: String,
    val timelineStartMs: Long,
    val sourceInMs: Long,
    val durationMs: Long,
) {
    val timelineEndMs: Long get() = timelineStartMs + durationMs
}

class Media3Backend(context: Context) : PlaybackBackend {
    private val appContext = context.applicationContext
    private val player: ExoPlayer = ExoPlayer.Builder(appContext).build()
    private var ranges: List<Range> = emptyList()
    private var generation: Long = -1

    @Volatile
    override var decoderName: String? = null
        private set

    @Volatile
    override var droppedFrames: Int = 0
        private set

    override val videoFps: Float
        get() = player.videoFormat?.frameRate ?: 0f

    @Volatile
    override var lastSeekLatencyMs: Long = 0
        private set

    override val backendName: String = "Media3 ExoPlayer (MediaCodec)"

    private var seekStartedAtMs: Long = 0
    private val seekLogInternal = ArrayDeque<String>()
    override val seekLog: List<String> get() = synchronized(seekLogInternal) { seekLogInternal.toList() }
    private fun logSeek(entry: String) = synchronized(seekLogInternal) {
        seekLogInternal.addLast(entry)
        while (seekLogInternal.size > 20) seekLogInternal.removeFirst()
    }

    init {
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                // Hardware MediaCodec verification surface: c2.* / OMX.* names.
                this@Media3Backend.decoderName = decoderName
            }

            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long,
            ) {
                this@Media3Backend.droppedFrames += droppedFrames
            }

            override fun onPositionDiscontinuity(
                eventTime: AnalyticsListener.EventTime,
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK && seekStartedAtMs > 0) {
                    lastSeekLatencyMs = System.currentTimeMillis() - seekStartedAtMs
                    seekStartedAtMs = 0
                }
            }
        })
    }

    override fun attach(surfaceView: SurfaceView) {
        player.setVideoSurfaceView(surfaceView)
    }

    override fun setPlan(segments: List<SegmentUi>, generation: Long) {
        if (generation == this.generation) return
        this.generation = generation
        val newRanges = mergeRanges(segments)
        // Split/trim that leaves playable ranges identical must NOT rebuild
        // media sources: setMediaSources+prepare interrupts playback and
        // recreates decoders. Preserve position and playWhenReady as-is.
        if (newRanges == ranges) {
            logSeek("setPlan gen=$generation ranges unchanged (${ranges.size}) — decoder kept")
            return
        }
        val wasPlaying = player.playWhenReady
        val pos = positionMs()
        ranges = newRanges
        val dataSourceFactory = DefaultDataSource.Factory(appContext)
        val sources: List<MediaSource> = ranges.map { range ->
            val item = MediaItem.fromUri(Uri.parse(range.uri))
            val base = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(item)
            ClippingMediaSource(
                base,
                range.sourceInMs * 1000,
                (range.sourceInMs + range.durationMs) * 1000,
            )
        }
        player.setMediaSources(sources)
        player.prepare()
        if (ranges.isNotEmpty()) seekTo(pos.coerceAtMost(ranges.last().timelineEndMs - 1).coerceAtLeast(0))
        player.playWhenReady = wasPlaying
    }

    private fun mergeRanges(segments: List<SegmentUi>): List<Range> {
        val out = mutableListOf<Range>()
        for (seg in segments) {
            val last = out.lastOrNull()
            if (seg.continuous && last != null) {
                out[out.lastIndex] = last.copy(durationMs = last.durationMs + seg.durationMs)
            } else {
                out += Range(seg.sourceUri, seg.timelineStartMs, seg.sourceInMs, seg.durationMs)
            }
        }
        return out
    }

    override fun play() {
        if (player.playbackState == Player.STATE_ENDED) seekTo(0)
        player.play()
    }

    override fun pause() = player.pause()

    override fun seekTo(timelineMs: Long) {
        if (ranges.isEmpty()) { logSeek("seek ${timelineMs}ms ignored: empty plan"); return }
        // Seek into a gap lands on the next range start (preview skips
        // gaps; export preserves them via Composition gaps).
        val idx = ranges.indexOfFirst { timelineMs < it.timelineEndMs }
            .let { if (it == -1) ranges.lastIndex else it }
        logSeek("seek ${timelineMs}ms -> range $idx @${ranges[idx].timelineStartMs}ms playing=${player.playWhenReady}")
        val range = ranges[idx]
        val offset = (timelineMs - range.timelineStartMs)
            .coerceIn(0, (range.durationMs - 1).coerceAtLeast(0))
        seekStartedAtMs = System.currentTimeMillis()
        val wasPlayWhenReady = player.playWhenReady
        player.seekTo(idx, offset)
        // Seeking must never change play/pause state.
        if (player.playWhenReady != wasPlayWhenReady) {
            player.playWhenReady = wasPlayWhenReady
        }
    }

    override fun positionMs(): Long {
        if (ranges.isEmpty()) return 0
        val idx = player.currentMediaItemIndex.coerceIn(0, ranges.lastIndex)
        return ranges[idx].timelineStartMs + player.currentPosition
    }

    override val isPlaying: Boolean get() = player.isPlaying

    override fun release() = player.release()
}
