//! Command edits with undo/redo. UI sends commands; core owns the document.

use crate::document::{Clip, ClipId, Document, TrackId};
use crate::time::RationalTime;

#[derive(Clone, Debug, PartialEq)]
pub enum Command {
    AddClip { track: TrackId, clip: Clip },
    RemoveClip { clip: ClipId },
    MoveClip { clip: ClipId, new_start: RationalTime },
    TrimClip { clip: ClipId, new_source_in: RationalTime, new_duration: RationalTime },
    SplitClip { clip: ClipId, at: RationalTime },
    /// Inverse-only: undo a split.
    #[doc(hidden)]
    SplitUndo { left: ClipId, right: ClipId, orig_duration: RationalTime },
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum EditError {
    TrackNotFound,
    ClipNotFound,
    InvalidSplit,
    InvalidTrim,
}

/// Applies commands, keeping inverse operations for undo/redo.
pub struct Editor {
    pub document: Document,
    undo_stack: Vec<Command>,
    redo_stack: Vec<Command>,
}

impl Editor {
    pub fn new(document: Document) -> Self {
        Self { document, undo_stack: vec![], redo_stack: vec![] }
    }

    pub fn apply(&mut self, cmd: Command) -> Result<(), EditError> {
        let inverse = self.execute(&cmd)?;
        self.undo_stack.push(inverse);
        self.redo_stack.clear();
        Ok(())
    }

    pub fn undo(&mut self) -> Result<bool, EditError> {
        match self.undo_stack.pop() {
            None => Ok(false),
            Some(inverse) => {
                let redo = self.execute(&inverse)?;
                self.redo_stack.push(redo);
                Ok(true)
            }
        }
    }

    pub fn redo(&mut self) -> Result<bool, EditError> {
        match self.redo_stack.pop() {
            None => Ok(false),
            Some(cmd) => {
                let inverse = self.execute(&cmd)?;
                self.undo_stack.push(inverse);
                Ok(true)
            }
        }
    }

    fn execute(&mut self, cmd: &Command) -> Result<Command, EditError> {
        match cmd {
            Command::AddClip { track, clip } => {
                let t = self.document.track_mut(*track).ok_or(EditError::TrackNotFound)?;
                t.clips.push(clip.clone());
                t.clips.sort_by_key(|c| c.start);
                Ok(Command::RemoveClip { clip: clip.id })
            }
            Command::RemoveClip { clip } => {
                for t in &mut self.document.tracks {
                    if let Some(pos) = t.clips.iter().position(|c| c.id == *clip) {
                        let removed = t.clips.remove(pos);
                        return Ok(Command::AddClip { track: t.id, clip: removed });
                    }
                }
                Err(EditError::ClipNotFound)
            }
            Command::MoveClip { clip, new_start } => {
                let c = self.clip_mut(*clip)?;
                let old = c.start;
                c.start = *new_start;
                Ok(Command::MoveClip { clip: *clip, new_start: old })
            }
            Command::TrimClip { clip, new_source_in, new_duration } => {
                if new_duration.is_negative() || *new_duration == RationalTime::ZERO {
                    return Err(EditError::InvalidTrim);
                }
                let c = self.clip_mut(*clip)?;
                let inverse = Command::TrimClip {
                    clip: *clip,
                    new_source_in: c.source_in,
                    new_duration: c.duration,
                };
                c.source_in = *new_source_in;
                c.duration = *new_duration;
                Ok(inverse)
            }
            Command::SplitClip { clip, at } => {
                let (track_id, orig) = self
                    .document
                    .find_clip(*clip)
                    .map(|(t, c)| (t, c.clone()))
                    .ok_or(EditError::ClipNotFound)?;
                if *at <= orig.start || *at >= orig.end() {
                    return Err(EditError::InvalidSplit);
                }
                let left_dur = *at - orig.start;
                let right = Clip {
                    id: self.document.alloc_id(),
                    source_uri: orig.source_uri.clone(),
                    start: *at,
                    source_in: orig.source_in + left_dur,
                    duration: orig.duration - left_dur,
                };
                let right_id = right.id;
                self.clip_mut(*clip)?.duration = left_dur;
                let t = self.document.track_mut(track_id).ok_or(EditError::TrackNotFound)?;
                t.clips.push(right);
                t.clips.sort_by_key(|c| c.start);
                // Inverse: remove right half and restore duration via trim.
                // Represented as a dedicated sequence through RemoveClip+Trim
                // is not atomic, so undo of split uses TrimClip on left after
                // removing right — handled by SplitUndo wrapper below.
                Ok(Command::SplitUndo { left: *clip, right: right_id, orig_duration: orig.duration })
            }
            Command::SplitUndo { left, right, orig_duration } => {
                // Remove right, restore left duration; inverse re-splits.
                let at = self
                    .document
                    .find_clip(*right)
                    .map(|(_, c)| c.start)
                    .ok_or(EditError::ClipNotFound)?;
                self.execute(&Command::RemoveClip { clip: *right })?;
                let c = self.clip_mut(*left)?;
                c.duration = *orig_duration;
                Ok(Command::SplitClip { clip: *left, at })
            }
        }
    }

    fn clip_mut(&mut self, id: ClipId) -> Result<&mut Clip, EditError> {
        self.document
            .tracks
            .iter_mut()
            .find_map(|t| t.clips.iter_mut().find(|c| c.id == id))
            .ok_or(EditError::ClipNotFound)
    }
}

// Internal inverse-only command (not part of the public edit vocabulary
// conceptually, but kept in the enum for simplicity in v0.1).
impl Command {
    #[doc(hidden)]
    pub fn split_undo(left: ClipId, right: ClipId, orig_duration: RationalTime) -> Self {
        Command::SplitUndo { left, right, orig_duration }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn editor_with_clip() -> (Editor, ClipId) {
        let mut ed = Editor::new(Document::new("test", 30, 1));
        let clip = Clip {
            id: 1,
            source_uri: "file:///a.mp4".into(),
            start: RationalTime::ZERO,
            source_in: RationalTime::ZERO,
            duration: RationalTime::new(10, 1),
        };
        ed.apply(Command::AddClip { track: 1, clip }).unwrap();
        (ed, 1)
    }

    #[test]
    fn add_undo_redo() {
        let (mut ed, id) = editor_with_clip();
        assert!(ed.document.find_clip(id).is_some());
        assert!(ed.undo().unwrap());
        assert!(ed.document.find_clip(id).is_none());
        assert!(ed.redo().unwrap());
        assert!(ed.document.find_clip(id).is_some());
    }

    #[test]
    fn move_and_trim_undo() {
        let (mut ed, id) = editor_with_clip();
        ed.apply(Command::MoveClip { clip: id, new_start: RationalTime::new(5, 1) }).unwrap();
        ed.apply(Command::TrimClip {
            clip: id,
            new_source_in: RationalTime::new(2, 1),
            new_duration: RationalTime::new(6, 1),
        })
        .unwrap();
        let (_, c) = ed.document.find_clip(id).unwrap();
        assert_eq!(c.start, RationalTime::new(5, 1));
        assert_eq!(c.duration, RationalTime::new(6, 1));
        ed.undo().unwrap();
        ed.undo().unwrap();
        let (_, c) = ed.document.find_clip(id).unwrap();
        assert_eq!(c.start, RationalTime::ZERO);
        assert_eq!(c.duration, RationalTime::new(10, 1));
    }

    #[test]
    fn split_and_undo() {
        let (mut ed, id) = editor_with_clip();
        ed.apply(Command::SplitClip { clip: id, at: RationalTime::new(4, 1) }).unwrap();
        assert_eq!(ed.document.tracks[0].clips.len(), 2);
        assert_eq!(ed.document.duration(), RationalTime::new(10, 1));
        ed.undo().unwrap();
        assert_eq!(ed.document.tracks[0].clips.len(), 1);
        assert_eq!(ed.document.duration(), RationalTime::new(10, 1));
        ed.redo().unwrap();
        assert_eq!(ed.document.tracks[0].clips.len(), 2);
    }

    #[test]
    fn invalid_split_rejected() {
        let (mut ed, id) = editor_with_clip();
        assert_eq!(
            ed.apply(Command::SplitClip { clip: id, at: RationalTime::ZERO }),
            Err(EditError::InvalidSplit)
        );
    }
}
