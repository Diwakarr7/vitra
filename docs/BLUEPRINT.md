# Premium Android Video Editor — Blueprint

**Working title:** TBD (name/brand decision pending)
**Owner:** divvu
**Reference device:** OnePlus Pad 3 (Snapdragon 8 Elite, 13.2" 144Hz, stylus + keyboard)
**Date:** 2026-12-29
**Status:** Blueprint v2 — research merged 2026-12-29; decisions marked **[DECIDE]** are still open

---

## 1. The promise

A professional video editor that respects the user:

- No paywall. No watermark. No account. No subscription. Ever.
- Open-source, offline-first, local-first.
- Designed for a large Android tablet first — not shrunk from desktop, not stretched from phone.
- Premium means **fewer, flawless features**, not more features.

**Standard-setting claim:** the first Android editor where preview, colour, audio and export are frame-accurate, colour-consistent, and fast enough that the tablet disappears.

## 2. Positioning

| Inspiration | What we take | What we refuse |
|---|---|---|
| DaVinci Resolve | Colour depth, node thinking, audio seriousness, workspaces | Desktop UI density on touch |
| After Effects | Compositions, keyframe graph, masks, parenting | Timeline hostility, slow preview |
| CapCut | Speed, captions, templates, social exports | Paywalls, watermark, account, cloud dependence |
| LumaFusion | Proof pros will pay/use tablet editors | Closed source, iOS-first feature lag |

**Differentiator:** every timeline layer can open into its own node graph. Simple on the surface, deep underneath. Glass chrome floats over the preview; solid surfaces do the serious work.

## 3. Non-negotiables (the premium rules)

1. **Performance budgets are law.** Measured on the Pad 3 every build: cold start, project open, scrub latency, dropped frames in preview, export speed, thermal behaviour. A feature that breaks budget does not ship.
2. **Frame accuracy.** Rational time (never float seconds), audio clock as master, sample-accurate audio edits, frame-accurate cuts/trims/exports.
3. **Colour honesty.** 10-bit/HDR-aware pipeline, scopes, LUTs, preview colour == export colour. No fake "filters" as colour grading.
4. **Glass restraint.** Liquid Glass (LiquidDroid) only where UI floats: transport, workspace switcher, quick tools, menus. Timeline, scopes, inspector: solid, dark, precise.
5. **Input is a feature.** Stylus (masks/rotoscoping, pressure), keyboard shortcuts, mouse hover/right-click, touch gestures — each designed, none bolted on.
6. **Trust.** Autosave journal, crash recovery, media relinking, external SSD editing, open project format. A pro must trust it with paid work.
7. **No dark patterns.** No telemetry by default, no upsell UI, no account wall, no cloud requirement. This is the brand.
8. **Ship like a studio.** Named releases, changelog, demo projects, docs, public benchmarks.

## 4. Architecture

```text
Kotlin / Jetpack Compose UI  (LiquidDroid glass chrome, solid work surfaces)
        │  commands / immutable snapshots
Rust Document + Timeline Core (project model, undo/redo, keyframes, rational time)
        │
Render Graph (wgpu / Vulkan, WGSL effects, node DAG, render cache)
        ├── Media Engine (MediaCodec HW decode/encode, decoder pool, proxies)
        └── Audio Engine (AAudio, Rust mixer, audio = master clock)
Cache / proxies / waveforms / thumbnails (background, thermal-aware)
```

### Core model
- **Everything is a composition:** timeline = composition, nested clip = composition, text/shape/adjustment/mask = layers. Each layer can open into a node graph.
- **Every property is animatable from day one** (keyframes + easing graph), even if UI exposes it later.
- **Every edit is a command** with undo/redo. UI sends commands, receives snapshots; UI never mutates the document directly.
- **Render DAG:** source → transform → mask → colour → effect → composite. Node cache keyed by clip revision, frame time, resolution, settings, shader version.
- **Preview and export share graph semantics.** Preview may adapt resolution/drop frames; export is exact.

### Media
- MediaCodec hardware decode/encode first; software fallback only where needed.
- Decoder pool + preroll for scrubbing; target zero-copy via AHardwareBuffer → Vulkan.
- Automatic proxies for demanding footage; background waveform/thumbnail/scene jobs with thermal limits.
- External SSD over USB-C as first-class media location.

### Audio
- Audio clock is the master playback clock.
- Rust mixer: gain, pan, EQ, compressor, ducking; reverb later.
- AAudio callback consumes prepared PCM only — no locks, allocations, or I/O in the realtime thread.
- Loudness meters (LUFS) in Audio workspace.

### Storage / project format
- Open, versioned project format: folder/zip with JSON document + assets manifest.
- Media referenced by URI + content hash for relinking.
- Autosave journal + crash recovery from v0.1.
- OpenTimelineIO interchange later; OpenColorIO concepts for colour management.

### Effects / plugins
- Built-in WGSL shader effects with manifests.
- Community shader packs before native plugins.
- WASM plugins later for generators/analysers.
- **Blood:** isolated experiment behind a C ABI only. Pre-alpha (opened 2026-12-22, Android cross-compile-only, no staticlib yet) — spike it, never bet the editor on it.

### AI
- Optional, downloadable, removable model packs. Offline-first. No cloud/account.
- Licences shown in-app. AI writes editable keyframes/captions into the project — never a black box that breaks export.
- Candidates: auto captions, beat detection, background removal, subject tracking.

## 5. UI / design system

- **Workspaces:** Edit · Colour · Motion · Audio · Deliver — one project, five rooms.
- **Glass layer (LiquidDroid):** transport bar, workspace switcher, floating tool dock, menus/sheets over preview. Rust+Rune+WGSL, Apache-2.0, Android 12+ arm64, Android 15+ best for live backdrops. Prototype in progress; must be tested over live video (SurfaceView capture limits) on Pad 3.
- **Solid layer:** timeline (custom Canvas/GPU: clips, waveforms, keyframes, bezier curves), scopes, inspector, media bin.
- **Fallbacks:** Haze (stable glass) for panels if LiquidDroid underperforms; plain blur/solid on older devices.
- Dark, precise, colour-neutral UI so footage is the only colour that matters. Accessibility: reduced transparency, contrast, large touch targets, keyboard-only operation.

## 6. Performance targets (to verify on Pad 3, not marketing)

- Smooth 4K30 multitrack preview with proxies; 4K60 single-track where codecs allow.
- Adaptive preview resolution: Full / 1/2 / 1/4, GPU render cache.
- Scrubbing that feels instant; playhead never waits for UI.
- Thermal-aware export that finishes without throttling surprises.
- 120/144Hz UI motion where the panel allows; glass at display rate or it gets cut.

## 7. Roadmap

### v0.1 — Trust core
Import (incl. external SSD), multitrack timeline, trim/split/ripple, preview, audio playback, export. Autosave + crash recovery. Liquid Glass transport/workspace chrome. **Goal: divvu edits a real video end-to-end and trusts it.**

### v0.3 — Creator speed
Keyframes + graph editor, text/titles, transitions, speed ramps, auto captions, templates, social export presets (9:16 / 1:1 / 16:9).

### v0.5 — Professional depth
Colour workspace (nodes, scopes, curves, LUTs, qualifiers), masks + stylus rotoscoping, chroma key, audio mixer (EQ/ducking/LUFS), adjustment clips, render queue, proxies polish.

### v1.0 — Standard-setter
Nested compositions, per-layer node graphs, tracking, plugin shader packs, OTIO interchange, public benchmark + demo projects, documentation site.

## 8. Open decisions

- **[DECIDE] Name & brand** — must feel premium, ownable, no "Pro/Studio" cliché unless earned.
- **[DECIDE] Licence** — recommendation: **GPL-3.0** so forks cannot become closed paywalled products. Alternative Apache-2.0 for maximum adoption. (Note: Veyra-Studio currently has no LICENSE file.)
- **[DECIDE] Audience order** — self-first vs creators vs professionals. Recommendation: build for divvu first, creators second, pros by depth.
- **[DECIDE] Blood spike** — timeboxed prototype (core lib + Kotlin shell + import/trim/preview/export on Pad 3) vs Rust-only. Recommendation: spike after v0.1 core is stable, behind C ABI.
- **[DECIDE] Repo strategy** — new repo separate from Veyra-Studio (recommended); Veyra remains the learning build / reference.
- **[DECIDE] Min Android version** — Android 12+ for LiquidDroid; Android 15+ for best glass. Recommendation: minSdk 31, glass quality tiers by API level.

## 9. Risks & mitigations

| Risk | Mitigation |
|---|---|
| LiquidDroid is days old (repo 2026-12-19, v0.4.0 preview 2026-12-27); 120 FPS claim unverified over live video | Prototype first on Pad 3; Haze fallback; glass budget in performance law |
| Blood pre-alpha, breaking changes, weak Android story | C-ABI isolation, timeboxed spike, Rust core remains foundation |
| Scope creep (DaVinci+AE+CapCut is three products) | Roadmap discipline: trust core → speed → depth → standard |
| Colour pipeline correctness is hard | Scopes + test charts + preview/export parity tests from v0.1 |
| Solo/small-team maintenance | Open format, shader packs, docs, community contributions under GPL |

## 10. Definition of premium (acceptance test)

The build is premium when a stranger can: open it on a tablet, import 4K footage from an SSD, cut a multitrack edit with glass controls floating over a colour-accurate preview, grade with scopes, mix audio to loudness, export without watermark/account/paywall — and never once feel the tablet struggle or the software beg.

---

*Next step after blueprint approval: name/brand + licence decision, then scaffold the new repo (Kotlin/Compose + Rust core + LiquidDroid prototype integration).*

---

## 11. Research v2 — features to steal, features to refuse

**Premium differentiator stack:** DaVinci-grade colour nodes + Fairlight-lite audio (both missing on iPad — Android can own them) + Final Cut magnetic/jog/stylus feel + CapCut speed (captions/beats/ramps) + Alight/AE motion depth — offline, open, no paywall.

- **Edit P0:** magnetic + track timeline hybrid (per-project toggle), source tape/sync-bin multicam (LumaFusion Android lacks multicam — open goal), jog wheel + stylus/keyboard precision trim.
- **Edit P1:** beat markers/auto beat sync, silence/filler removal, scene-cut detection.
- **Colour P0:** real node graph, PowerWindows/qualifiers, scopes, .cube LUT import. **P1:** adjustment clips (missing in LumaFusion Android).
- **Motion:** everything keyframable + graph editor in the data model day one; parenting/nulls/precomps, speed-curve presets, stylus draw-on; later vector/trim-paths, camera layers, expressions-lite (sandboxed).
- **Audio P0:** keyframeable level/pan/EQ, ducking, voiceover while playing. **P1:** enhance speech/voice isolation, LUFS/true-peak.
- **Deliver P0:** unlimited 4K HDR export, no watermark/login, external SSD editing. **P1:** subject-aware aspect reframe, render queue, alpha export. **P2:** OTIO/FCPXML interchange.
- **AI P1:** offline auto captions (word-by-word, multilingual), background removal with editable matte. **P2:** tracking, stabilization, optical-flow slow-mo, montage maker.
- **Refuse:** paywalled core features, watermark tiers, cloud/account dependence, generative credits, asset-store lock-in, phone-first cramped UI, node-graph-only interface, voice-clone/eye-contact gimmicks, iOS-first feature lag.

Market signal (socials, Dec 2026): CapCut Pad pushing desktop-power-on-tablet, Instagram Edits on iPad with LUTs, Premiere mobile marketing Android hard. Tablet editors are the war; nobody owns Android yet.

## 12. Research v2 — snappy hardware plan (OnePlus Pad 3)

**One rule: never let a pixel touch the CPU, never let the UI thread wait, never decode what you can cache.**

- **Zero-copy preview:** MediaCodec → Surface/ImageReader → AHardwareBuffer → Vulkan VkImage (external memory + YCbCr sampler) → wgpu render graph → SurfaceView swapchain. wgpu AHB import has gaps — spike raw Vulkan vs GLES external-OES vs SurfaceTexture in week 1, pick by measured frame time.
- **Codec engine:** probe MediaCodecList (hardware accel, profiles, max instances, performance points); decoder pool sized by instance/pixel-rate budget; NDK AMediaCodec in Rust core; strict lifecycle; low-latency mode for scrub, throughput mode for export. AV1 = decode only until proven; 10-bit 4:2:2/ProRes/RAW → proxies.
- **Instant scrub:** short-GOP/all-intra proxies on import, thumbnail sprite index, preroll + decoder pool, GPU frame cache, adaptive preview resolution, precomputed multi-resolution waveforms.
- **Adreno 830:** tile-friendly renderpasses, fused WGSL passes, half-float intermediates, pipeline precompile at project open, glass budget capped (area/radius/update rate; degrade during playback/export/thermal).
- **144Hz UI:** 6.94ms frame budget; Compose draw-phase state reads, custom GPU timeline, baseline profiles; high refresh only during interaction/playback; stylus historical samples + front-buffered ink.
- **Export:** HW HEVC/H.264 encode from render-graph surface, honest ETA, internal UFS first then copy to USB SSD (Pad 3 USB-C 3.2 Gen 1 = 5Gbps ceiling), HDR metadata preserved, Dolby Vision probed not promised.
- **NPU:** LiteRT + QNN HTP delegate for captions/segmentation/tracking; INT8/INT4, AOT compile, async, results as editable data; measure partial-delegation fallbacks.
- **Audio:** AAudio/Oboe exclusive MMAP, 48kHz, callback = prepared PCM only, audio clock master, granular scrub audio path.
- **Thermal:** ADPF thermal headroom + performance hints; proactive quality tiers (preview res, glass, background jobs, export cap) with hysteresis. Benchmark worst case: 4K export + charging + 144Hz + glass.

**Budgets to validate on Pad 3:** cold start <1.5s; project open to first frame <800ms cached; touch→UI <16ms; scrub p95 <33ms with instant thumbnail; UI p95 <6.9ms at 144Hz; 4K30 multitrack preview with proxies, <1% dropped video, 0 dropped audio; glass on/off = no measurable preview fps drop; 4K30 HEVC export ≥1.5× realtime sustained 10 min; 0 audio underruns.

**First validation spike:** MediaCodec→AHB→Vulkan preview of 4K60 HEVC + 4K AV1, proxy scrub, glass overlay on/off, FrameMetrics/Perfetto, 10-min thermal export. This de-risks the whole premium claim.

## 13. Research v2 — open-source leverage (adopt / reference / avoid)

Licence baseline: Apache-2.0, MIT/BSD, LGPL-2.1 are GPL-3.0-compatible with notices. Code licence ≠ model-weights licence — every AI pack needs a manifest (source, revision, SHA-256, code + weights licences).

**Adopt:**
- **Media3 Transformer** (Apache-2.0) — supporting/fallback export, codec validation; never canonical project model.
- **FFmpeg libraries selectively** — own pinned NDK build, narrow Rust FFI for probing/exotic codecs/audio analysis/proxies; avoid nonfree components; FFmpegKit is retired, do not use its artifacts.
- **OpenTimelineIO + EDL** (Apache-2.0) — interchange only, Rust subset parser/writer; internal model stays richer.
- **ACES-style colour + .cube LUTs in WGSL** now; OpenColorIO phased later (no WGSL emission, Android not a listed platform).
- **whisper.cpp** (MIT code+weights) — offline captions; small-q5/q8 default, turbo-q8 quality pack. sherpa-onnx selectively with whitelisted weights.
- **MediaPipe** segmentation/landmarks (Apache-2.0), **MODNet** quality matting, **Robust Video Matting** (GPL-3.0), **EdgeTAM** track-anything pack (Apache-2.0).
- **LiteRT** primary vision runtime + **ONNX Runtime** second; QNN optional acceleration only, never required.
- **One glass engine behind our own `GlassSurface` abstraction** — Haze (mature blur/panels) vs Kyant Backdrop (true lens) bake-off; LiquidDroid cherry-picked components/shaders, pinned commit, not wholesale dependency yet.

**Reference:** MLT/GStreamer-GES semantics, mpv/libplacebo colour/HDR/scaling algorithms ported to WGSL, Olive DAG/cache (and its scope-explosion cautionary tale), Kdenlive proxies/scopes, Shotcut filter hierarchy, SAM2 quality ceiling, Rune/Blood watchlist.

**Avoid:** MLT/GStreamer/mpv as engine, FFmpegKit artifacts, non-commercial weights (RMBG, EdgeSAM, SAM3, FastSAM), Rune/Blood foundations, stacking multiple glass capture systems.

**Critical glass-over-video note:** Haze/Kyant capture Compose layers; a SurfaceView preview cannot be captured, so glass would refract UI, not video. True refraction over video means rendering hero glass in our own wgpu pass sampling the preview texture — LiquidDroid's WGSL shaders are worth studying for exactly this. One capture owner, quality tiers, reduced-transparency fallback.

**Hygiene from day one:** SBOM, THIRD_PARTY_NOTICES, model-pack manifests, pinned/vendored young dependencies, corresponding source + build scripts for GPL-3.0 releases.

## 14. Backward compatibility — premium on every device, not only Pad 3

**Principle:** Pad 3 is the reference device, not the minimum device. Same project, same features, gracefully scaled quality. Never punish older hardware with missing core features; degrade resolution/effects/AI speed, not capability or trust.

### Device tiers (detected at runtime, user-overridable)
| Tier | Example class | Experience |
|---|---|---|
| **Flagship** | Snapdragon 8 Elite/Gen 3, Dimensity 9300+, Tensor G4+; 12GB+ RAM; 120Hz+ | Full glass refraction, 4K multitrack + proxies, NPU AI, HDR pipeline |
| **Performance** | Snapdragon 8 Gen 1/2, Dimensity 8200+, 8GB RAM | Glass blur + light lens, 4K single / 1080p multitrack, GPU AI |
| **Mainstream** | Snapdragon 7-series, Dimensity 7000-series, 6–8GB RAM | Frosted/solid chrome, 1080p timeline with proxies, smaller AI models |
| **Essential** | Older 64-bit, 4–6GB RAM, Android 10–12 | Solid UI, proxy-first editing, 720p/1080p export, captions small model, everything still works |

### Compatibility rules
- **minSdk target: Android 10 (API 29)** for core editing if feasible; glass tiers by API: refraction Android 13+, blur Android 12+, solid/frosted below. LiquidDroid is an enhancement layer, never a gate.
- **64-bit ARM first**, x86_64 for Chromebooks/emulators; 32-bit only if demand proves it (codec/RAM limits make pro editing unrealistic).
- **Capability probing, never device-name hardcoding:** MediaCodec instances/profiles, Vulkan version/features, RAM, refresh rate, HDR display, stylus, USB speed. Features unlock by capability, not brand.
- **Adaptive budgets per tier:** preview resolution, proxy size, decoder pool, cache size, glass quality, AI model size, background-job concurrency — all scale; timeline accuracy, colour honesty, autosave/recovery never scale down.
- **Project portability:** a project made on Pad 3 opens on an old phone (proxies regenerate, effects render at lower preview quality, export still exact). No tier-locked projects.
- **Form factors:** tablet landscape first, then foldables, phones (single-column workspaces), Chromebooks (keyboard/mouse). Responsive layout, not separate apps.
- **Testing matrix:** at least one device/emulator per tier in CI; publish per-tier benchmark numbers with each release. A release that only flies on Pad 3 is not premium, it is a demo.
- **Honest UI:** show the active tier and why (e.g. "Preview ½ — thermal"), let users force quality up/down. No silent downgrades, no fake "Pro unlock" for hardware they already own.

## 15. Essentials audit — gaps found 2026-12-29

### Product essentials not yet explicit
- **Onboarding + sample project:** first-run teaches by editing a real demo timeline, not a slideshow. Empty-state design for media bin/timeline/export.
- **Accessibility:** TalkBack labels, focus order, reduced transparency/motion, contrast, scalable text, colour-blind-safe scopes/markers, haptics toggle.
- **Localization:** string externalization day one, RTL layout, multilingual captions/fonts (Indic scripts included), locale number/timecode formats.
- **Fonts & assets licensing:** only open-licensed bundled fonts/templates/music; user font import; licence shown per asset pack.
- **Subtitle/caption formats:** SRT/VTT/ASS import-export, burn-in vs sidecar, caption safe areas.
- **Timecode & metadata:** drop-frame/non-drop, source timecode preservation, EXIF/GPS privacy stripping option, export metadata control.
- **Variable frame rate handling:** phone/screen-recording VFR conform without audio drift — a top real-world failure mode.
- **Storage management:** cache/proxy size visibility, per-project cleanup, low-storage warnings before export, SD/USB eject safety.
- **External display:** clean preview / scopes on second screen via USB-C/HDMI or cast; presentation mode.
- **Backup without account:** project archive export/import, optional user-chosen folder sync (Syncthing/Drive/etc. via SAF), never mandatory cloud.

### Engineering essentials
- **Testing:** golden-frame render tests (preview==export), colour chart tests, timeline command property tests, codec matrix tests, per-tier device lab, Macrobenchmark/FrameMetrics in CI.
- **Crash/ANR handling:** opt-in crash reports with local log export; no telemetry by default; safe-mode project open (disable effects/AI).
- **Security:** sandboxed plugins/shader packs, untrusted project/media parsing fuzzing, no arbitrary code from project files.
- **Distribution:** Play Store + F-Droid + direct APK, reproducible builds, signing-key custody/backup plan, update channel that respects no-account promise.
- **Legal:** codec patent awareness (prefer device encoders), Dolby/HDR trademark care, name trademark search, contributor licence/DCO, SBOM + notices (already in §13).

### Still-open decisions (from §8)
Name/brand, licence (GPL-3.0 recommended), audience order, Blood spike, repo strategy, min Android version (now: core Android 10 target, glass tiers above).

## 16. New Android tech scan — late Dec 2026

X direct search returned no verifiable posts beyond the LiquidDroid post already assessed; findings from web/official sources.

### Blueprint-changing
1. **Android 17 QPR2 native backdrop blur** — `RenderNode.setBackdropRenderEffect()` and `SurfaceView.setBlurRegions()` blur behind controls over video. Solves glass-over-preview natively on new devices. Glass strategy becomes tiered: QPR2 native → Haze/Kyant/LiquidDroid → blur → solid. LiquidDroid = enhancement/reference, not long-term dependency.
2. **FilmCraft + Klipp exist** — pure-Rust NLE (MIT/Apache-2.0, wgpu, MCP commands) and a Kotlin/Compose Android editor on its engine via JNI + Media3 (GPL-3.0, Android 10+). Urgent build-vs-reuse spike before scaffolding our Rust core; differentiation = tablet/glass/colour/premium polish.
3. **Android 17 mandatory large-screen resizability + app memory limits** (target API 37) — responsive window-size-class layouts, free-form/desktop mode, per-tier memory budgets are mandatory, not optional.
4. **16 KB page-size deadline Feb 1, 2027** — every native `.so` (ours, FFmpeg, whisper, QNN) must be 16 KB-aligned; CI gate from day one, pinned NDK.

### Adopt / spike
- Compose 1.13 stable + Material3 1.5 (progressive blur, shapes); watch 1.14 backdrop APIs.
- Haze 2.3.0 experimental native backdrop — spike vs QPR2 API.
- Media3 1.11/1.12 — supporting path confirmed; watch hardware-buffer graph, check Play Services effects offline/licence.
- `androidx.webgpu` alpha — spike for glass-over-video pass vs Rust wgpu / `wgpu_external_frame` AHB import.
- AppFunctions/Android MCP — design Rust commands agent-ready now, expose non-destructive functions later.
- LiteRT 2.3 + QNN AOT for SM8750; parakeet-ultra vs whisper.cpp caption bake-off on Pad 3 (weights licence check).

### Watch
Photo picker customization, predictive back mandatory (API 36), UniFFI + cargo-ndk for Rust↔Kotlin bridge, developer verification 2027 distribution impact. Rune/Blood maturity unchanged.

## 17. Final architecture — locked 2026-12-30

### Stack
- **UI:** Kotlin + Jetpack Compose 1.13 / Material3 Expressive foundation, custom design system (dark neutral, one accent, spring motion). Custom GPU/Canvas timeline. Adaptive layouts (tablet/foldable/phone/Chromebook), predictive back, Android 17 resizability.
- **Glass:** own `GlassSurface` abstraction, tiered — Android 17 QPR2 native backdrop blur → LiquidDroid/Kyant/Haze refraction (Android 13+) → frosted blur (12+) → solid. Glass floats over preview only; timeline/scopes/inspector solid. Hero glass rendered in wgpu pass sampling preview texture where needed.
- **Core:** Rust document/timeline engine. Rational time, command-based edits with undo/redo, immutable snapshots to UI, every property animatable, everything-is-a-composition, per-layer node graph. UniFFI for API surface, raw JNI for hot paths. Agent-ready commands (AppFunctions/MCP later).
- **Render:** wgpu/Vulkan render DAG shared by preview and export; ACES-style colour + .cube LUTs in WGSL; node cache keyed by revision/time/resolution/settings.
- **Media:** MediaCodec hardware decode/encode, decoder pool, zero-copy AHardwareBuffer→Vulkan target, short-GOP proxies, thumbnail index. Media3 Transformer supporting export; selective FFmpeg libraries for exotic codecs/probing; OTIO interchange.
- **Audio:** AAudio/Oboe exclusive low-latency, audio clock master, Rust mixer.
- **AI:** offline packs only — whisper.cpp (vs parakeet bake-off), MediaPipe/EdgeTAM, LiteRT + optional QNN. Editable outputs, licence manifest per pack.
- **Compatibility:** min core Android 10/API 29 target, 64-bit ARM first + x86_64, four capability tiers, quality scales never capability, portable projects.
- **Build hygiene:** 16 KB page alignment CI gate, SBOM + THIRD_PARTY_NOTICES, golden-frame preview=export tests, per-tier benchmarks, reproducible builds.
- **Experiments isolated:** Blood spike behind C ABI, Rune reference only, FilmCraft/Klipp build-vs-reuse spike before core scaffolding.

### Still open (divvu to decide)
Name/brand, licence (GPL-3.0 recommended), repo name + public/private, Blood spike timing.
