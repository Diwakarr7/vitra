# Spike: FilmCraft / Klipp / Cutlass — build vs reuse for Vitra

_Date: 2026-12-30. Method: web/GitHub README and repo metadata review; no code cloned, built, or benchmarked. Claims below are as reported by the projects unless noted._

## Verdict summary

| Project | Verdict | One-line reason |
|---|---|---|
| **FilmCraft** (pure-Rust NLE) | **Reference + selective reuse candidates; do not adopt as core** | MIT/Apache-2.0 and architecturally close (Rust, wgpu, command engine), but alpha (~56% "ready for real work" self-assessed), desktop/web-first, own software codecs instead of MediaCodec, and a Premiere-clone document model that fights Vitra's everything-is-a-composition/node design. |
| **Klipp** (Kotlin/Compose Android on FilmCraft) | **Reference heavily; reuse patterns, not wholesale code** | Closest existing proof of our exact stack on Android 10+ arm64, GPL-3.0 compatible, but a hobby project whose preview/export depends on modified Media3 forks and workarounds Vitra deliberately avoids. |
| **Cutlass** (Rust, cross-platform) | **Reference; ignore as foundation** | MIT/Apache-2.0, real Android app, huge breadth, but desktop-first, own Rust codecs, breadth-over-polish; useful for effects/agent/MCP ideas, not our core. |

**Bottom line:** Build Vitra's own Rust core as planned. Borrow *ideas and test discipline* from all three; consider cherry-picking small, well-isolated FilmCraft crates (time/geom/color/interchange) only after a code-level audit and pin. Do not fork any of them.

---

## 1. FilmCraft

Evidence: <https://fossengineer.com/filmcraft-rust-video-editor/> · <https://pyshine.com/filmcraft/> · linked as the engine from <https://github.com/Flabbjaxaren/klipp>

- **What:** Clean-room Premiere Pro workflow reimplementation in pure Rust; macOS/Windows/Linux + WebAssembly browser build. ~17k stars reported; alpha, self-assessed ~86% feature breadth / ~56% ready for real work (re-measured 2026-10-10 per README reporting).
- **Licence:** MIT OR Apache-2.0 — fully compatible with Vitra's GPL-3.0 (keep notices; combined work ships GPL-3.0).
- **Architecture:** Layered Cargo workspace, nothing below front ends depends on UI/OS APIs:
  - Codecs/containers: `h264`, `h264enc`, `hevc`, `vp9`, `prores`, `aac`, `opus`, `isobmff`, `matroska`, `avi`, `bitstream` — own Rust codecs from specs, no FFmpeg inside (FFmpeg only as test oracle).
  - Foundations: `time`, `geom`, `color`, `frame`, `media`, `text`, `project`, `audio-dsp`. Exact integer/rational frame time.
  - Editing: `edit`, `codecs`, `captions`, `format`, `interchange` (FCP7 XML, FCPXML, OTIO, EDL, AAF, OMF reported).
  - Rendering: `render` CPU reference compositor + `gpu` wgpu compositor sampling YUV from decoder, linear-light blending; CPU path is the oracle the GPU path is tested against.
  - Engine: `engine` command registry (650+ commands), session, undo (copy-on-write `Arc<Project>` snapshots), jobs, autosave; `automation` exposes MCP + JSON-lines. UI is swappable `ui-egui`.
  - Test support: `testkit` (FFmpeg oracles/fixtures), `golden` golden-image tests; `cargo xtask ci` checks layering rules.
- **Android maturity:** None upstream — desktop/web only. Android exists only via Klipp's JNI bridge. No MediaCodec path; software Rust codecs would burn battery/thermals vs hardware decode on the Pad 3 and older tiers.
- **Reuse candidates (audit first, pin rev):** `time` (rational time), `geom`, `color`, `interchange` (OTIO/EDL/FCPXML), `captions`, golden-test methodology. Avoid: codecs (patent/perf/MediaCodec mismatch), `project`/`edit` model (Premiere-shaped), `ui-egui`.
- **Borrow as ideas:** command registry as single source of truth for UI + MCP/agent; CPU oracle vs GPU golden tests (= our preview=export tests); copy-on-write snapshots for cheap undo; layering-rule CI; honest parity tracking.
- **Risks:** alpha churn, huge workspace, Premiere-parity roadmap ≠ Vitra roadmap, clean-room/trademark sensitivity around Premiere workflow cloning, sibling repos (craft-fonts/libs) coupling.

## 2. Klipp

Evidence: <https://github.com/Flabbjaxaren/klipp>

- **What:** Multi-track Android editor, Kotlin/Jetpack Compose on FilmCraft engine via JNI (`Session::execute`), Media3 playback/export. Android 10+ arm64, tested on vivo X300 Ultra + OnePlus 12, 41 releases, ~1,719 commits at review. Self-described hobby project, no warranty.
- **Licence:** GPL-3.0-only as distributed (JNI bridge GPL-3.0-or-later) — directly compatible with Vitra GPL-3.0. Caveats: spektrafilm tables CC BY-SA 4.0, FFmpeg LGPL-2.1+ (ProRes/CineForm only), modified Media3 (Apache-2.0) — any reuse must carry the full `THIRD_PARTY.md`/`LICENSES/` inventory discipline Klipp itself models well.
- **Android maturity:** The most relevant data point we have. Proves: Compose + Rust JNI + Media3 works on Android 10+; cargo-ndk arm64 build; whisper.cpp captions/text-based editing; node colour, scopes, LUTs, proxies, render cache, HDR/10-bit; touch gestures (swipe-cut, trim loupe, pinch zoom); experimental magnetic timeline + simple mode on one project model.
- **MediaCodec/wgpu approach — the warning:** No wgpu preview. Export = Media3 Transformer multi-layer compositor; preview = CompositionPlayer limitation workaround (bottom layer in main player, upper layers as muted ExoPlayers in TextureView synced to playhead, still-frame LivePreview while dragging). It vendors **modified** Media3 effect/transformer/ExoPlayer forks (RGBA16F chain, single-renderer cuts, open-GOP tail frames). That is exactly the maintenance trap Vitra's own wgpu render graph avoids.
- **Borrow:** JNI bridge shape (`Session::execute` command boundary), touch gesture vocabulary, text-based editing UX, licensing inventory practice, regression harness idea (frame-exact playback/export checks via agent bridge), GPU-vs-CPU connected tests, deliberate FilmCraft rev pinning.
- **Do not reuse wholesale:** phone-first UI (Vitra is tablet-first/glass), Media3 forks, FilmCraft document model inheritance, hobby-project bus factor, projects-in-app storage limitations.
- **Risks:** single maintainer, fast churn, preview architecture ceiling, third-party licence sprawl if copied blindly.

## 3. Cutlass

Evidence: <https://github.com/1mrnewton/cutlass>

- **What:** Rust timeline editor for macOS/Windows/Linux/iOS/Android (Android 9+, Play + APK), ~147 stars, ~7,017 commits, 11 releases at review. Built-in AI assistant + MCP server (`cutlass mcp`), on-device ML tools, 294 effects / 229 transitions claimed.
- **Licence:** MIT OR Apache-2.0 — GPL-3.0 compatible with notices.
- **Architecture:** Shared Rust crates (`model`, `session`, `editor`, `eval`, `engine`, `render`, `playback`, `export`, `codecs`, `containers`, `effects`, `text`, `captions`, `ml`, `agent`); desktop egui, iOS SwiftUI + Android Kotlin Compose via `crates/ffi` + bindings; `platform-android` for system hardware codecs/sound. Own Rust codecs, no FFmpeg; hardware HEVC only via system encoder on macOS/Windows per README.
- **Android maturity:** Real but second-class: README states phones do less than desktop (enhance, denoise, optical flow, relight, motion blur, multicam creation, assistant desktop-only; AI remove photos-only). Young project, unsigned non-Mac builds.
- **Borrow:** agent/MCP design (assistant edits via same requests as timeline, one undo step per turn, asks before sending data off-device), FFI bindings structure, effects taxonomy, "Later" dimmed-feature honesty, downloadable model/sticker pack pattern with signed index.
- **Ignore as foundation:** breadth-first scope, own-codec CPU cost on Android tiers, desktop-first priorities, assistant/cloud-credits direction conflicts with Vitra's no-account promise.
- **Risks:** small community, rapid feature sprawl, model-download licensing per pack unverified, quality depth unproven vs claims.

---

## Recommendation for Vitra

1. **Build our own core** (Rust document/timeline + wgpu DAG + MediaCodec zero-copy) — none of the three gives us tablet-first glass, MediaCodec hardware path, and composition/node model together.
2. **Reference Klipp first** for Android/JNI/touch/licensing lessons; **FilmCraft second** for command-engine, interchange, and golden-test discipline; **Cutlass third** for agent/MCP and effects taxonomy.
3. **Selective reuse gate:** only small FilmCraft foundation crates (`time`, `geom`, `color`, `interchange`) after code audit, pinned rev, notices in `THIRD_PARTY_NOTICES`, and golden tests in our CI. Re-evaluate if FilmCraft exits alpha or gains an Android/MediaCodec path.
4. **Competitive note:** Klipp + Cutlass prove demand and set a feature floor (text-based editing, node colour, proxies, captions). Vitra differentiates on tablet/glass/premium polish, preview=export honesty, and backward-compatible tiers.
