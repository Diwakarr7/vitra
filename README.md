# Vitra

**Edit in glass.**

Vitra is a premium, professional video editor for Android — open-source, no paywalls, no watermark, no account, offline-first.

Built tablet-first (reference device: OnePlus Pad 3), with backward compatibility for older devices: quality scales with hardware, capability never does.

## Promise

- No paywall, no watermark, no subscription, no account — ever
- Open-source (GPL-3.0)
- Offline-first, local-first; your footage stays yours
- iOS-style Liquid Glass UI, tiered by device capability
- DaVinci-grade colour, After Effects-style motion, CapCut-speed creation

## Architecture (locked)

- **UI:** Kotlin + Jetpack Compose, custom design system, custom GPU timeline
- **Glass:** tiered — Android 17 QPR2 native backdrop blur → LiquidDroid/Kyant/Haze refraction → frosted blur → solid
- **Core:** Rust document/timeline engine (rational time, command edits, everything-is-a-composition, per-layer node graph)
- **Render:** wgpu/Vulkan DAG shared by preview and export, ACES-style colour + LUTs in WGSL
- **Media:** MediaCodec zero-copy, proxies, decoder pool; Media3 supporting export, selective FFmpeg, OTIO interchange
- **Audio:** AAudio exclusive low-latency, audio clock master
- **AI:** offline packs only, editable outputs, licence manifest per pack
- **Compatibility:** Android 10+ core, four capability tiers, portable projects

Full design: [docs/BLUEPRINT.md](docs/BLUEPRINT.md)

## Status

Blueprint locked. LiquidDroid glass prototype in progress. FilmCraft/Klipp build-vs-reuse spike next, then core scaffolding.

## Licence

GPL-3.0 — so Vitra can never become a closed, paywalled fork.
