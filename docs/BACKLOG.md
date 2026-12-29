# Vitra Backlog — architecture frozen 2026-12-30

No further architectural expansion until the engine proves smooth, reliable editing on the OnePlus Pad 3 (see MILESTONE-ENGINE.md).

## Engineering
- Media preflight analysis (codecs, VFR, HDR metadata)
- Incremental waveform generation
- Decoder health monitoring + auto-recovery
- Export verification (duration/resolution/audio/decodability)
- Project migration system
- Frame-accuracy test suite (cuts, dup frames, drift)

## Professional features
- Match Frame, comparison viewer, adjustment layers, compound clips
- Customizable workspaces, clean external preview, project consolidation

## Adaptive workspace (favourite)
7:5 Pad 3 display; auto-switch by input with manual override:
- Touch — spacious, gesture timeline
- Keyboard/mouse — compact, more tracks, shortcuts
- Stylus — precision masking/curves/keyframes

## Advanced editing (post-engine-proof)
- Professional trimming: ripple / roll / slip / slide from core
- Dual-frame trim preview (outgoing + incoming)
- **Render in Place** (strongest) — cached render of effects-heavy comps, editable original preserved
- Selective attribute copying (colour/transform/keyframes/audio/masks/effects)
- Edit comparison mode (alternative cuts without media duplication)
- Smart playback around cuts (±2s loop)
