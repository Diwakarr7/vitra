//! Vitra core: document/timeline engine.
//!
//! Rational time, command-based edits with undo/redo. The Kotlin/Compose UI
//! sends commands and receives snapshots; it never mutates the document.

pub mod command;
pub mod document;
pub mod time;

pub use command::{Command, EditError, Editor};
pub use document::{Clip, Document, Track, TrackKind};
pub use time::RationalTime;
