# Vitra — Session Architecture (adopted 2026-12-30)

Keep Kotlin + Rust + Vulkan. Reorganize internally so Rust, Kotlin, Media3 and Vulkan never independently manage the same timeline.

```
Kotlin/Compose UI → JNI/UniFFI → Rust ProjectSession
  ProjectSession → Document+Timeline, History (undo/redo/recovery)
  Document → Immutable PlaybackPlan → Preview Engine / Export Engine
  Preview/Export → MediaCodec/Media3, Vulkan/wgpu, Audio Engine
  Shared Resource Manager → Media + GPU (global memory budget)
```

## ProjectSession (P0, before JNI integration completes)

```rust
pub struct ProjectSession {
    document: Arc<Document>,
    history: TimelineHistory,
    revision: u64,             // document changes
    persisted_revision: u64,   // successfully saved changes
    playback_generation: u64,  // invalidates stale playback requests/frames
    playback_plan: Arc<PlaybackPlan>,
}
```

Prevents delayed frames after seeking, stale audio after edits, unnecessary decoder restarts.

## P0
- Central Rust ProjectSession — single source of truth
- Immutable playback plans — consistent preview and export
- Stable clip and asset IDs — reliable undo/redo/recovery
- Single playback clock — no A/V drift (Media3 owns timing in phase 1; native audio engine later)
- Separate document and playback state — no unnecessary engine rebuilds

## P1
- Global memory manager (process-wide budgeting)
- Incremental render graph updates
- Independent playback backend (Media3 → MediaCodec+Vulkan migration path)
- Versioned project serialization

## Playback stages (never two competing engines)
1. Media3 + hardware decoding (initial validation)
2. MediaCodec + Vulkan (advanced preview)
3. Rust + AAudio (professional mixing, after basic playback stable)
4. Independent deterministic offline export

## Pad 3 rule
Splitting a clip without changing content = zero visible playback impact. Recognize uninterrupted source ranges; avoid decoder recreation away from keyframes. Decoder reuse + preroll, GPU texture pooling, latest-request-wins seeking, adaptive preview resolution, background proxies.

## Postponed
Blood, multiple AI runtimes, advanced Liquid Glass, WASM plugins, full node compositing, custom native audio mixing until basic playback is stable.
