# Vitra — Engine Milestone Acceptance Criteria

_Visual development frozen until the engine is functional. The next APK must demonstrate a working editing engine._

| Requirement | Target |
|---|---|
| Rust integration | `libvitra_core.so` packaged and loaded |
| JNI bridge | Real commands and immutable snapshots |
| Media import | Actual device videos |
| Hardware decoding | MediaCodec verified |
| Playback | Play, pause, seek and resume |
| Audio sync | Within one video frame during stable playback |
| Timeline | Real split, trim, undo and redo |
| Stability | 10-minute continuous playback without crashes |

- Use Media3 for initial playback validation; future Vulkan rendering pipeline stays independent.
- Fix Rust correctness issues before connecting the timeline to the UI — bugs must not carry into the integrated editor.
- Runtime performance/responsiveness/thermal behaviour must be tested on the OnePlus Pad 3; static inspection is not acceptance.

## Real-world acceptance test (Pad 3)
Import multiple 4K videos → 100 consecutive edits → rapid scrub without freezing → synced audio → background/reopen → recover interrupted project → export correctly. Foundation proven only then.

## Scope discipline
Specs frozen. Vulkan earns its place by Media3 benchmarks/compositing need. Rust core stays small: project state, timeline math, commands, undo/redo, playback plans, persistence. Build the smoothest reliable offline tablet editor first — not Resolve+AE+CapCut simultaneously.
