# Vitra — Building Blocks, Roadmap & Progress

_Last updated: 2026-12-30_

## Building blocks

| Block | Technology | Role |
|---|---|---|
| UI shell | Kotlin + Jetpack Compose 1.13 / Material3 Expressive, custom design system | Adaptive tablet/foldable/phone/Chromebook UI, accessibility, predictive back |
| Glass | Own `GlassSurface` abstraction; tiered: Android 17 QPR2 native backdrop blur → LiquidDroid/Kyant/Haze refraction → frosted blur → solid | iOS-style Liquid Glass floating over preview only |
| Timeline UI | Custom GPU/Canvas | Clips, waveforms, keyframes, playhead at 144Hz |
| Core engine | Rust (UniFFI API, raw JNI hot paths) | Document/timeline: rational time, command edits + undo/redo, everything-is-a-composition, per-layer node graph |
| Render graph | wgpu/Vulkan DAG, WGSL shaders | Preview = export, ACES-style colour, .cube LUTs, node cache |
| Media | MediaCodec (zero-copy AHardwareBuffer→Vulkan), decoder pool, proxies; Media3 Transformer supporting export; selective FFmpeg; OTIO interchange | Hardware decode/encode, instant scrubbing |
| Audio | AAudio/Oboe exclusive, Rust mixer | Audio clock master, sample-accurate |
| AI (offline packs) | whisper.cpp / parakeet, MediaPipe, EdgeTAM, LiteRT + optional QNN | Captions, background removal, tracking — editable outputs |
| Compatibility | Capability probing, 4 tiers, Android 10+ core | Quality scales, capability never does |
| Hygiene | GPL-3.0, SBOM, THIRD_PARTY_NOTICES, 16 KB alignment CI, golden-frame tests | Trust + Play/F-Droid readiness |

Experiments isolated: Blood spike behind C ABI; FilmCraft/Klipp build-vs-reuse spike.

## Roadmap

- **Phase 1 Engine core (now)** — import/probe ✅, playback/seek/scrub ✅, split/trim/move/delete/undo, multitrack V1/V2/A1, export, autosave/recovery, Pad 3 acceptance gate. Phase-gate builds only; no per-feature APKs.
- **v0.1 Trust core** — colour basics + LUTs, audio/waveforms, text/titles, transitions, transform (crop/scale/rotate/opacity/blend), proxies, export presets (9:16/1:1/16:9), project system (relink/consolidate/version history/SSD), diagnostics.
- **v0.3 Creator speed** — captions, beat sync, speed ramps, silence removal, masking, chroma key, stabilization, effects library (blur/glow/sharpen/denoise), keyframes.
- **v0.5 Professional depth** — node colour, scopes, HDR/10-bit colour management, multicam, keyframe graph editor, Fairlight-lite audio (EQ/denoise/ducking/loudness), compound clips, adjustment layers, Render in Place, Vulkan if benchmarks demand.
- **v1.0 Standard-setter** — Liquid Glass polish, motion/compositing depth, offline AI packs, OTIO round-trip, per-tier benchmarks, Play/F-Droid.

## Progress

- [x] Product promise + premium rules locked
- [x] Architecture finalized (Compose / Rust / wgpu / MediaCodec / AAudio)
- [x] Feature, hardware, open-source, new-Android-tech research merged into blueprint
- [x] Backward-compatibility tiers + essentials audit
- [x] Name chosen: **Vitra** — "Edit in glass"
- [x] Public repo live: github.com/Diwakarr7/vitra (GPL-3.0)
- [x] LiquidDroid glass prototype APK built (glass stand-in; real LiquidDroid swap pending approval)
- [ ] Real LiquidDroid integration + Pad 3 FPS/thermal measurement
- [ ] FilmCraft/Klipp build-vs-reuse spike
- [ ] Scaffold app + Rust core in repo
- [ ] Zero-copy preview spike (MediaCodec → AHardwareBuffer → Vulkan)
- [ ] v0.1 trust core
