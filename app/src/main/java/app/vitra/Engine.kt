package app.vitra

import org.json.JSONArray
import org.json.JSONObject

/**
 * Engine boundary: Kotlin sends JSON commands, receives immutable session
 * snapshots (revision counters + document + playback plan). Native Rust
 * ProjectSession is the source of truth; MirrorEngine is the fallback behind
 * the same interface if libvitra_core.so fails to load.
 */

object NativeCore {
    val loaded: Boolean = try {
        System.loadLibrary("vitra_core")
        true
    } catch (t: Throwable) {
        false
    }

    external fun nativeReset(name: String): String
    external fun nativeApply(commandJson: String): String
    external fun nativeUndo(): String
    external fun nativeRedo(): String
    external fun nativeSnapshot(): String
    external fun nativeLoad(documentJson: String): String
    external fun nativeMarkSaved(): String
    external fun nativeBeginGesture(): String
    external fun nativeEndGesture(): String
}

data class ClipUi(
    val id: Long,
    val sourceUri: String,
    val startMs: Long,
    val sourceInMs: Long,
    val durationMs: Long,
) {
    val endMs: Long get() = startMs + durationMs
}

data class SegmentUi(
    val clipId: Long,
    val sourceUri: String,
    val timelineStartMs: Long,
    val sourceInMs: Long,
    val durationMs: Long,
    val continuous: Boolean,
) {
    val timelineEndMs: Long get() = timelineStartMs + durationMs
}

data class SessionUi(
    val revision: Long,
    val persistedRevision: Long,
    val playbackGeneration: Long,
    val clips: List<ClipUi>,
    val segments: List<SegmentUi>,
    val durationMs: Long,
    val documentJson: String,
) {
    val isDirty: Boolean get() = revision != persistedRevision
}

interface EditorEngine {
    val isNative: Boolean
    fun apply(commandJson: String): SessionUi?
    fun undo(): SessionUi?
    fun redo(): SessionUi?
    fun snapshot(): SessionUi?
    fun load(documentJson: String): SessionUi?
    fun markSaved(): SessionUi?
    fun reset(name: String): SessionUi?
    fun beginGesture(): SessionUi?
    fun endGesture(): SessionUi?
}

fun parseSession(json: String): SessionUi? {
    if (json.startsWith("ERROR:")) return null
    return try {
        val root = JSONObject(json)
        val doc = root.getJSONObject("document")
        val clips = mutableListOf<ClipUi>()
        val tracks = doc.optJSONArray("tracks") ?: JSONArray()
        for (i in 0 until tracks.length()) {
            val track = tracks.getJSONObject(i)
            if (track.optString("kind") != "video") continue
            val arr = track.optJSONArray("clips") ?: JSONArray()
            for (j in 0 until arr.length()) {
                val c = arr.getJSONObject(j)
                clips += ClipUi(
                    id = c.getLong("id"),
                    sourceUri = c.optString("sourceUri"),
                    startMs = timeMs(c.getJSONObject("start")),
                    sourceInMs = timeMs(c.getJSONObject("sourceIn")),
                    durationMs = timeMs(c.getJSONObject("duration")),
                )
            }
        }
        val plan = root.getJSONObject("plan")
        val segs = mutableListOf<SegmentUi>()
        val segArr = plan.optJSONArray("segments") ?: JSONArray()
        for (i in 0 until segArr.length()) {
            val s = segArr.getJSONObject(i)
            segs += SegmentUi(
                clipId = s.getLong("clipId"),
                sourceUri = s.optString("sourceUri"),
                timelineStartMs = s.getLong("timelineStartMs"),
                sourceInMs = s.getLong("sourceInMs"),
                durationMs = s.getLong("durationMs"),
                continuous = s.optBoolean("continuous"),
            )
        }
        SessionUi(
            revision = root.getLong("revision"),
            persistedRevision = root.getLong("persistedRevision"),
            playbackGeneration = root.getLong("playbackGeneration"),
            clips = clips.sortedBy { it.startMs },
            segments = segs,
            durationMs = plan.getLong("durationMs"),
            documentJson = doc.toString(),
        )
    } catch (t: Throwable) {
        null
    }
}

private fun timeMs(t: JSONObject): Long {
    val num = t.getLong("num")
    val den = t.getLong("den")
    return if (den == 0L) 0 else Math.round(num * 1000.0 / den)
}

class NativeEngine : EditorEngine {
    override val isNative = true
    override fun apply(commandJson: String) = parseSession(NativeCore.nativeApply(commandJson))
    override fun undo() = parseSession(NativeCore.nativeUndo())
    override fun redo() = parseSession(NativeCore.nativeRedo())
    override fun snapshot() = parseSession(NativeCore.nativeSnapshot())
    override fun load(documentJson: String) = parseSession(NativeCore.nativeLoad(documentJson))
    override fun markSaved() = parseSession(NativeCore.nativeMarkSaved())
    override fun reset(name: String) = parseSession(NativeCore.nativeReset(name))
    override fun beginGesture() = parseSession(NativeCore.nativeBeginGesture())
    override fun endGesture() = parseSession(NativeCore.nativeEndGesture())
}

/**
 * Kotlin mirror of Rust command semantics, used only if the native library
 * fails to load. Same JSON in, same snapshot shape out.
 */
class MirrorEngine : EditorEngine {
    override val isNative = false
    private var clips: List<ClipUi> = emptyList()
    private val undoStack = ArrayDeque<List<ClipUi>>()
    private val redoStack = ArrayDeque<List<ClipUi>>()
    private var revision = 0L
    private var persisted = 0L
    private var generation = 0L
    private var nextId = 100L
    private var gestureBase: List<ClipUi>? = null

    override fun apply(commandJson: String): SessionUi? {
        val root = try { JSONObject(commandJson) } catch (t: Throwable) { return null }
        val before = clips
        val next = when (root.optString("type")) {
            "add" -> {
                val c = root.getJSONObject("clipData")
                val clip = ClipUi(
                    c.getLong("id"), c.optString("sourceUri"),
                    c.getLong("start"), c.getLong("sourceIn"), c.getLong("duration"),
                )
                if (clip.durationMs <= 0 || clips.any { it.id == clip.id }) return null
                (clips + clip).sortedBy { it.startMs }
            }
            "remove" -> clips.filterNot { it.id == root.getLong("clip") }
            "move" -> clips.map {
                if (it.id == root.getLong("clip")) it.copy(startMs = root.getLong("newStart")) else it
            }.sortedBy { it.startMs }
            "trim" -> {
                val dur = root.getLong("newDuration")
                if (dur <= 0 || root.getLong("newSourceIn") < 0) return null
                clips.map {
                    if (it.id == root.getLong("clip"))
                        it.copy(sourceInMs = root.getLong("newSourceIn"), durationMs = dur) else it
                }
            }
            "split" -> {
                val id = root.getLong("clip")
                val at = root.getLong("at")
                val orig = clips.find { it.id == id } ?: return null
                if (at <= orig.startMs || at >= orig.endMs) return null
                val left = orig.copy(durationMs = at - orig.startMs)
                val right = orig.copy(
                    id = if (root.has("rightId")) root.getLong("rightId") else nextId++,
                    startMs = at,
                    sourceInMs = orig.sourceInMs + (at - orig.startMs),
                    durationMs = orig.endMs - at,
                )
                (clips.filterNot { it.id == id } + left + right).sortedBy { it.startMs }
            }
            else -> return null
        }
        if (gestureBase == null) undoStack.addLast(before)
        redoStack.clear()
        clips = next
        revision++; generation++
        return snapshot()
    }

    override fun undo(): SessionUi? {
        if (undoStack.isEmpty()) return snapshot()
        redoStack.addLast(clips)
        clips = undoStack.removeLast()
        revision++; generation++
        return snapshot()
    }

    override fun redo(): SessionUi? {
        if (redoStack.isEmpty()) return snapshot()
        undoStack.addLast(clips)
        clips = redoStack.removeLast()
        revision++; generation++
        return snapshot()
    }

    override fun snapshot(): SessionUi {
        val segs = clips.mapIndexed { i, c ->
            val prev = clips.getOrNull(i - 1)
            SegmentUi(
                c.id, c.sourceUri, c.startMs, c.sourceInMs, c.durationMs,
                continuous = prev != null && prev.sourceUri == c.sourceUri &&
                    prev.endMs == c.startMs && prev.sourceInMs + prev.durationMs == c.sourceInMs,
            )
        }
        return SessionUi(
            revision, persisted, generation, clips, segs,
            clips.maxOfOrNull { it.endMs } ?: 0,
            documentJson(),
        )
    }

    override fun load(documentJson: String): SessionUi? {
        // Reuse native-format parsing by wrapping in a session envelope.
        val wrapped = JSONObject()
            .put("revision", 0).put("persistedRevision", 0).put("playbackGeneration", 0)
            .put("document", JSONObject(documentJson))
            .put("plan", JSONObject().put("generation", 0).put("durationMs", 0)
                .put("segments", JSONArray()))
        val parsed = parseSession(wrapped.toString()) ?: return null
        clips = parsed.clips
        undoStack.clear(); redoStack.clear()
        revision = 0; persisted = 0; generation++
        nextId = (clips.maxOfOrNull { it.id } ?: 99) + 1
        return snapshot()
    }

    override fun markSaved(): SessionUi {
        persisted = revision
        return snapshot()
    }

    override fun reset(name: String): SessionUi {
        clips = emptyList(); undoStack.clear(); redoStack.clear()
        revision = 0; persisted = 0; generation++
        return snapshot()
    }

    override fun beginGesture(): SessionUi {
        if (gestureBase == null) gestureBase = clips
        return snapshot()
    }

    override fun endGesture(): SessionUi {
        gestureBase?.let { base ->
            if (base != clips) undoStack.addLast(base)
            gestureBase = null
        }
        return snapshot()
    }

    private fun documentJson(): String {
        val arr = JSONArray()
        for (c in clips) {
            arr.put(
                JSONObject().put("id", c.id).put("sourceUri", c.sourceUri)
                    .put("start", JSONObject().put("num", c.startMs).put("den", 1000))
                    .put("sourceIn", JSONObject().put("num", c.sourceInMs).put("den", 1000))
                    .put("duration", JSONObject().put("num", c.durationMs).put("den", 1000))
            )
        }
        return JSONObject().put("version", 1).put("name", "Untitled")
            .put("fpsNum", 30).put("fpsDen", 1).put("nextId", nextId)
            .put("tracks", JSONArray()
                .put(JSONObject().put("id", 1).put("kind", "video").put("clips", arr))
                .put(JSONObject().put("id", 2).put("kind", "audio").put("clips", JSONArray())))
            .toString()
    }
}

fun createEngine(): EditorEngine =
    if (NativeCore.loaded) NativeEngine() else MirrorEngine()
