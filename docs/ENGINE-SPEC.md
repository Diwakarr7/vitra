# Vitra — Engine Engineering Specification

_Status: v0.1 draft, 2026-12-30. Companion to BLUEPRINT.md. This spec exists because architecture quality is unverified until working code + device benchmarks exist. Every claim here must be validated on the OnePlus Pad 3 (reference) and one device per compatibility tier._

## 1. GPU / hardware-buffer interoperability (highest risk)

- Validate before committing: MediaCodec → AHardwareBuffer → Vulkan external memory + YCbCr sampler import on Adreno 830, measuring conversion passes the driver inserts.
- Spike matrix (week 1): raw Vulkan AHB import vs wgpu HAL (`wgpu_external_frame`) vs GLES external-OES/EGLImage vs SurfaceTexture. Pick by measured frame time, not preference.
- Fallback ladder: zero-copy import → GPU conversion pass → CPU upload (correctness only, flagged in diagnostics).
- Frame ownership: decoder owns buffer until fence signalled; render graph borrows with explicit lifetime token; buffer returned to codec pool only after GPU completion fence. No use-after-release, ever — enforced by Rust ownership + fence waits.
- Synchronization: acquire/release fences on every AHB handoff; timeline semaphores where available; never CPU-block the UI thread on a fence.

## 2. Memory budgets (per tier, enforced)

| Budget | Flagship | Performance | Mainstream | Essential |
|---|---|---|---|---|
| GPU frame/node cache | 512 MB | 384 MB | 256 MB | 128 MB |
| Decoder instances | probe, ≤6 | ≤4 | ≤3 | ≤2 |
| Proxy cache (disk) | user-set, default 4 GB | 2 GB | 1 GB | 512 MB |
| Thumbnail/waveform cache | 256 MB | 192 MB | 128 MB | 64 MB |
| AI model resident | ≤1 GB | ≤512 MB | ≤256 MB | small model only |

- Android 17 app memory limits: budgets shrink proactively on `onTrimMemory` / memory-limit signals; caches evict LRU, preview resolution steps down before OOM risk.
- All allocations in hot paths pooled; zero allocation in audio callback and timeline draw.

## 3. Threading, concurrency, backpressure

- Thread ownership: UI (Compose) / Render (Vulkan submit) / Decode pool / Audio callback (realtime) / Background jobs (proxies, waveforms, AI) / Core (document commands, single-writer).
- Document core is single-writer; UI sends commands, receives immutable snapshots. No shared mutable state across threads.
- Bounded queues everywhere with explicit backpressure: decode → render (drop preview frames, never block audio), background jobs (thermal + concurrency caps, cancellable), export (bounded encoder queue).
- Cancellation: every job carries a token; scrubbing cancels stale decode/render work; project close joins all workers deterministically.

## 4. Audio

- AAudio exclusive MMAP is requested, never assumed. Fallback: shared mode → OpenSL/AudioTrack path, with latency measured and shown in diagnostics.
- Disconnection recovery: route change (BT/USB/speaker) rebuilds stream, re-anchors clock, no timeline jump >1 frame; underrun counter exposed.
- Clock sync: audio sample clock is master; video frames presented against audio timestamps; drift correction by frame repeat/drop, never audio resample glitches.
- Callback rules: prepared PCM only; no locks, allocations, file I/O, or JNI in realtime thread.

## 5. Failure recovery

- Codec death / decoder error: recreate instance, resume from last good frame, surface honest error if source is corrupt.
- GPU device loss: rebuild pipelines from graph state; project document unaffected (Rust core owns truth).
- Crash recovery: autosave journal + command log replay; safe-mode open disables effects/AI.
- Thermal: ADPF headroom drives quality tiers with hysteresis (preview res → glass → background jobs → export fps).

## 6. Performance validation gates

No feature merges without measurement on reference device:
- Cold start <1.5s; project open to first frame <800ms cached
- Scrub update <33ms p95 with proxy; UI p95 <6.9ms at 144Hz, jank <1%
- 4K30 multitrack preview: 0 dropped audio, <1% dropped video
- Export 4K30 HEVC ≥1.5× realtime sustained 10 min, plugged + unplugged
- Golden-frame tests: preview frame == export frame (hash tolerance defined)
- Per-tier benchmark published with each release

## 7. Scope discipline

Advanced features land incrementally after engine validation. Blood remains an isolated experiment behind a C ABI until ecosystem maturity. Implementation feasibility is the risk to retire first: zero-copy spike → audio clock spike → glass-over-video spike, in that order.

## 8. Flagship-first: OnePlus Pad 3 reference device

Develop flagship-first: optimize for the Pad 3, establish its performance ceiling, then scale down for older devices without compromising editing accuracy. Never compromise the flagship experience to accommodate budget hardware; quality scales, capability and accuracy do not.

| Hardware | Optimization |
|---|---|
| Snapdragon 8 Elite | Multithreaded Rust engine |
| Adreno 830 | Vulkan rendering, GPU texture pooling |
| Hexagon NPU | Offline AI where supported |
| 144Hz 3392×2400 7:5 display | High-refresh timeline/UI, tablet-native workspace |
| USB-C 3.2 (5Gbps) | External SSD editing (internal-first export) |
| Cooling | Thermal-aware sustained rendering |

Targets (require device benchmarks, not claims): 4K60 single-track real-time; 4K30 multitrack real-time with adaptive proxies; timeline 120–144Hz; scrub <33ms with proxies; A/V sync within one frame; 4K30 HEVC export 1.5× real-time sustained; zero audio underruns.

## 9. Pad 3 improvements (adopted 2026-12-30)

1. **Adaptive refresh rate** — OnePlus whitelists 144Hz apps; never assume it. Request preferred rates: timeline scroll 120–144Hz, playback 120Hz (divides 24/30/60 evenly), idle 60Hz or lower. Measure actual rate in diagnostics.
2. **Performance modes** — Performance / Balanced / Efficiency (preview quality, thermal, GPU/battery trade-offs).
3. **Built-in diagnostics from day one** — actual hardware decoder, preview FPS + dropped frames, CPU/GPU/memory where measurable, A/V sync error, seek latency, thermal status, active backend. Built alongside the engine, not after (Veyra Studio lesson: measurable evidence for every playback/seek/audio problem).
4. **Predictive frame caching** — pre-decode by playback direction/scrub behaviour; immediate visual feedback while seeking (latest-request-wins).
5. **Crash-proof editing** — incremental autosave, transactional updates, crash recovery, version history, safe external-SSD disconnect recovery.
6. **Desktop keyboard early** — Space play/pause, J/K/L shuttle, S split, Ctrl+Z / Ctrl+Shift+Z, arrows frame-step, I/O in-out.
7. **Performance regression testing** — same reference project every major build; degradation caught immediately.

## 10. Professional foundations (adopted 2026-12-30)

Priority before advanced effects/AI: non-destructive editing, smart caching, precise scrubbing, reliable Android lifecycle.

1. **Non-destructive always** — originals preserved; every edit is an instruction.
2. **One gesture = one undo** — drag/slider coalescing in history.
3. **Two-stage scrubbing** — cached/proxy frames while dragging; exact full-quality frame on release.
4. **Independent export sessions** — frozen snapshot; editing continues during export.
5. **Smart cache invalidation** — only affected clip/range re-renders.
6. **Automatic media relinking** — SSD disconnect/move preserves timeline + edits.
7. **Background/resume reliability** — project, playhead, selection, workspace restored.
8. **Precision controls** — frame stepping, magnetic snapping (adjustable), linked A/V, ripple + regular trim, stylus precision trim, zoom centred on playhead.
9. **Independent resolutions** — UI native, playback adaptive, paused HQ, scrub proxy, export exact.
10. **Battery/thermal intelligence** — shed background work/effects before playback quality; export resolution/fps/colour accuracy preserved under throttling.
