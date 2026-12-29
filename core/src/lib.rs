//! Vitra core: document/timeline engine.
//!
//! Rational time, command-based edits with undo/redo. The Kotlin/Compose UI
//! sends commands and receives snapshots; it never mutates the document.

pub mod command;
pub mod jni_bridge;
pub mod serialize;
pub mod session;
pub mod document;
pub mod time;

pub use command::{Command, EditError, Editor};
pub use document::{Clip, Document, Track, TrackKind};
pub use session::{PlaybackPlan, PlaybackSegment, ProjectSession};
pub use serialize::{document_from_json, document_to_json, ParseError};
pub use time::RationalTime;
