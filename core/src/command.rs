//! Command edits with undo/redo. UI sends commands; core owns the document.

use crate::document::{Clip, ClipId, Document, TrackId};
use crate::time::RationalTime;

#[derive(Clone, Debug, PartialEq)]
pub enum Command {
    AddClip { track: TrackId, clip: Clip },
    RemoveClip { clip: ClipId },
    MoveClip { clip: ClipId, new_start: RationalTime, new_track: Option<TrackId> },
    TrimClip { clip: ClipId, new_start: Option<RationalTime>, new_source_in: RationalTime, new_duration: RationalTime },
    SplitClip { clip: ClipId, at: RationalTime, right_id: Option<ClipId> },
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
    InvalidClip,
    DuplicateClip,
}

/// Applies commands, keeping inverse operations for undo/redo.
pub struct Editor {
    pub document: Document,
    /// Undo units: each unit is a group of inverse commands (one gesture =
    /// one undo unit, per ENGINE-SPEC foundations).
    undo_stack: Vec<Vec<Command>>,
    redo_stack: Vec<Vec<Command>>,
    gesture: Option<Vec<Command>>,
}

impl Editor {
    pub fn new(document: Document) -> Self {
        Self { document, undo_stack: vec![], redo_stack: vec![], gesture: None }
    }

    pub fn apply(&mut self, cmd: Command) -> Result<(), EditError> {
        let inverse = self.execute(&cmd)?;
        match &mut self.gesture {
            Some(group) => group.push(inverse),
            None => self.undo_stack.push(vec![inverse]),
        }
        self.redo_stack.clear();
        Ok(())
    }

    /// Begin coalescing subsequent commands into one undo unit.
    pub fn begin_gesture(&mut self) {
        if self.gesture.is_none() {
            self.gesture = Some(Vec::new());
        }
    }

    /// End gesture: the whole group becomes a single undo step.
    pub fn end_gesture(&mut self) {
        if let Some(group) = self.gesture.take() {
            if !group.is_empty() {
                self.undo_stack.push(group);
            }
        }
    }

    pub fn undo(&mut self) -> Result<bool, EditError> {
        self.end_gesture();
        match self.undo_stack.pop() {
            None => Ok(false),
            Some(group) => {
                let mut redo = Vec::new();
                for inverse in group.iter().rev() {
                    redo.push(self.execute(inverse)?);
                }
                redo.reverse();
                self.redo_stack.push(redo);
                Ok(true)
            }
        }
    }

    pub fn redo(&mut self) -> Result<bool, EditError> {
        self.end_gesture();
        match self.redo_stack.pop() {
            None => Ok(false),
            Some(group) => {
                let mut inverse = Vec::new();
                for cmd in &group {
                    inverse.push(self.execute(cmd)?);
                }
                self.undo_stack.push(inverse);
                Ok(true)
            }
        }
    }

    fn execute(&mut self, cmd: &Command) -> Result<Command, EditError> {
        match cmd {
            Command::AddClip { track, clip } => {
                if clip.start.is_negative()
                    || clip.source_in.is_negative()
                    || clip.duration.is_negative()
                    || clip.duration == RationalTime::ZERO
                {
                    return Err(EditError::InvalidClip);
                }
                if self.document.find_clip(clip.id).is_some() {
                    return Err(EditError::DuplicateClip);
                }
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
            Command::MoveClip { clip, new_start, new_track } => {
                if new_start.is_negative() {
                    return Err(EditError::InvalidClip);
                }
                let (old_track, old_start) = self
                    .document
                    .find_clip(*clip)
                    .map(|(t, c)| (t, c.start))
                    .ok_or(EditError::ClipNotFound)?;
                let target = new_track.unwrap_or(old_track);
                if self.document.track_mut(target).is_none() {
                    return Err(EditError::TrackNotFound);
                }
                // Detach then re-insert on target track (may be same track).
                let mut moved = None;
                for t in &mut self.document.tracks {
                    if let Some(pos) = t.clips.iter().position(|c| c.id == *clip) {
                        moved = Some(t.clips.remove(pos));
                        break;
                    }
                }
                let mut moved = moved.ok_or(EditError::ClipNotFound)?;
                moved.start = *new_start;
                let t = self.document.track_mut(target).ok_or(EditError::TrackNotFound)?;
                t.clips.push(moved);
                t.clips.sort_by_key(|c| c.start);
                Ok(Command::MoveClip {
                    clip: *clip,
                    new_start: old_start,
                    new_track: Some(old_track),
                })
            }
            Command::TrimClip { clip, new_start, new_source_in, new_duration } => {
                if new_source_in.is_negative()
                    || new_duration.is_negative()
                    || *new_duration == RationalTime::ZERO
                    || new_start.map_or(false, |v| v.is_negative())
                {
                    return Err(EditError::InvalidTrim);
                }
                let track_id = self.document.find_clip(*clip).map(|(t, _)| t)
                    .ok_or(EditError::ClipNotFound)?;
                let c = self.clip_mut(*clip)?;
                let inverse = Command::TrimClip {
                    clip: *clip,
                    new_start: Some(c.start),
                    new_source_in: c.source_in,
                    new_duration: c.duration,
                };
                if let Some(start) = new_start {
                    c.start = *start;
                }
                c.source_in = *new_source_in;
                c.duration = *new_duration;
                if let Some(t) = self.document.track_mut(track_id) {
                    t.clips.sort_by_key(|c| c.start);
                }
                Ok(inverse)
            }
            Command::SplitClip { clip, at, right_id } => {
                let (track_id, orig) = self
                    .document
                    .find_clip(*clip)
                    .map(|(t, c)| (t, c.clone()))
                    .ok_or(EditError::ClipNotFound)?;
                if *at <= orig.start || *at >= orig.end() {
                    return Err(EditError::InvalidSplit);
                }
                if let Some(rid) = right_id {
                    if self.document.find_clip(*rid).is_some() {
                        return Err(EditError::DuplicateClip);
                    }
                }
                let left_dur = *at - orig.start;
                let right = Clip {
                    id: right_id.unwrap_or_else(|| self.document.alloc_id()),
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
                Ok(Command::SplitClip { clip: *left, at, right_id: Some(*right) })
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

    pub(super) fn editor_with_clip_pub() -> (Editor, ClipId) { editor_with_clip() }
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
        ed.apply(Command::MoveClip { clip: id, new_start: RationalTime::new(5, 1), new_track: None }).unwrap();
        ed.apply(Command::TrimClip {
            clip: id,
                new_start: None,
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
        ed.apply(Command::SplitClip { clip: id, at: RationalTime::new(4, 1), right_id: None }).unwrap();
        assert_eq!(ed.document.tracks.iter().find(|t| t.id == 1).unwrap().clips.len(), 2);
        assert_eq!(ed.document.duration(), RationalTime::new(10, 1));
        ed.undo().unwrap();
        assert_eq!(ed.document.tracks.iter().find(|t| t.id == 1).unwrap().clips.len(), 1);
        assert_eq!(ed.document.duration(), RationalTime::new(10, 1));
        ed.redo().unwrap();
        assert_eq!(ed.document.tracks.iter().find(|t| t.id == 1).unwrap().clips.len(), 2);
    }

    #[test]
    fn move_between_tracks_undo() {
        let (mut ed, id) = editor_with_clip();
        ed.apply(Command::MoveClip {
            clip: id, new_start: RationalTime::new(2, 1), new_track: Some(3),
        }).unwrap();
        assert_eq!(ed.document.find_clip(id).unwrap().0, 3);
        ed.undo().unwrap();
        assert_eq!(ed.document.find_clip(id).unwrap().0, 1);
        assert_eq!(ed.document.find_clip(id).unwrap().1.start, RationalTime::ZERO);
        ed.redo().unwrap();
        assert_eq!(ed.document.find_clip(id).unwrap().0, 3);
    }

    #[test]
    fn invalid_split_rejected() {
        let (mut ed, id) = editor_with_clip();
        assert_eq!(
            ed.apply(Command::SplitClip { clip: id, at: RationalTime::ZERO, right_id: None }),
            Err(EditError::InvalidSplit)
        );
    }
}

#[cfg(test)]
mod property_tests {
    use super::*;

    // Deterministic xorshift RNG — property-style tests without external crates.
    struct Rng(u64);
    impl Rng {
        fn next(&mut self) -> u64 {
            let mut x = self.0;
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            self.0 = x;
            x
        }
        fn below(&mut self, n: u64) -> u64 {
            self.next() % n
        }
    }

    fn secs(v: i64) -> RationalTime {
        RationalTime::new(v, 1)
    }

    #[test]
    fn random_ops_undo_all_redo_all() {
        for seed in 1..40u64 {
            let mut rng = Rng(seed.wrapping_mul(0x9E3779B97F4A7C15).wrapping_add(1));
            let mut ed = Editor::new(Document::new("prop", 30, 1));
            let initial = ed.document.clone();
            let mut next_clip = 1u64;
            let mut applied = 0usize;
            for _ in 0..60 {
                let ids: Vec<ClipId> = ed.document.tracks.iter().flat_map(|t| t.clips.iter().map(|c| c.id)).collect();
                let op = rng.below(5);
                let cmd = match op {
                    0 => {
                        let id = next_clip;
                        next_clip += 1;
                        Command::AddClip {
                            track: 1,
                            clip: Clip {
                                id,
                                source_uri: format!("file:///{}.mp4", id),
                                start: secs(rng.below(30) as i64),
                                source_in: RationalTime::ZERO,
                                duration: secs(1 + rng.below(10) as i64),
                            },
                        }
                    }
                    1 if !ids.is_empty() => Command::RemoveClip {
                        clip: ids[rng.below(ids.len() as u64) as usize],
                    },
                    2 if !ids.is_empty() => Command::MoveClip {
                        clip: ids[rng.below(ids.len() as u64) as usize],
                        new_start: secs(rng.below(30) as i64),
                        new_track: Some([1u64, 3][rng.below(2) as usize]),
                    },
                    3 if !ids.is_empty() => Command::TrimClip {
                        clip: ids[rng.below(ids.len() as u64) as usize],
                        new_start: None,
                        new_source_in: secs(rng.below(3) as i64),
                        new_duration: secs(1 + rng.below(8) as i64),
                    },
                    4 if !ids.is_empty() => {
                        let id = ids[rng.below(ids.len() as u64) as usize];
                        let (_, c) = ed.document.find_clip(id).unwrap();
                        let (start, dur) = (c.start, c.duration);
                        if dur <= secs(1) {
                            continue;
                        }
                        Command::SplitClip {
                            clip: id,
                            at: start + RationalTime::new(dur.num, dur.den * 2),
                            right_id: None,
                        }
                    }
                    _ => continue,
                };
                if ed.apply(cmd).is_ok() {
                    applied += 1;
                    // Invariants after every op.
                    let mut seen = std::collections::HashSet::new();
                    for t in &ed.document.tracks {
                        let mut prev: Option<RationalTime> = None;
                        for c in &t.clips {
                            assert!(seen.insert(c.id), "duplicate clip id");
                            assert!(!c.start.is_negative() && !c.source_in.is_negative());
                            assert!(c.duration > RationalTime::ZERO);
                            if let Some(p) = prev {
                                assert!(p <= c.start, "clips not sorted");
                            }
                            prev = Some(c.start);
                        }
                    }
                }
            }
            let final_doc = ed.document.clone();
            for _ in 0..applied {
                assert!(ed.undo().unwrap(), "undo stack shorter than applied ops");
            }
            assert_eq!(ed.document.tracks.iter().map(|t| t.clips.len()).sum::<usize>(), 0);
            assert_eq!(ed.document.duration(), initial.duration());
            for _ in 0..applied {
                assert!(ed.redo().unwrap(), "redo stack shorter than applied ops");
            }
            assert_eq!(ed.document, final_doc, "redo-all must reproduce final document exactly (incl. ids)");
        }
    }

    #[test]
    fn validation_rejects_bad_edits() {
        let (mut ed, id) = super::tests::editor_with_clip_pub();
        assert_eq!(
            ed.apply(Command::MoveClip { clip: id, new_start: secs(-1), new_track: None }),
            Err(EditError::InvalidClip)
        );
        assert_eq!(
            ed.apply(Command::TrimClip {
                clip: id,
                new_start: None,
                new_source_in: secs(-1),
                new_duration: secs(5)
            }),
            Err(EditError::InvalidTrim)
        );
        assert_eq!(
            ed.apply(Command::AddClip {
                track: 1,
                clip: Clip {
                    id,
                    source_uri: "x".into(),
                    start: RationalTime::ZERO,
                    source_in: RationalTime::ZERO,
                    duration: secs(1),
                },
            }),
            Err(EditError::DuplicateClip)
        );
        // Failed applies must not pollute undo stack.
        assert!(ed.undo().unwrap()); // undoes the initial add
        assert!(!ed.undo().unwrap());
    }
}

#[cfg(test)]
mod gesture_tests {
    use super::*;

    #[test]
    fn one_gesture_one_undo() {
        let (mut ed, id) = super::tests::editor_with_clip_pub();
        ed.begin_gesture();
        for i in 1..=5 {
            ed.apply(Command::TrimClip {
                clip: id,
                new_start: None,
                new_source_in: RationalTime::new(i, 1),
                new_duration: RationalTime::new(10 - i, 1),
            })
            .unwrap();
        }
        ed.end_gesture();
        let (_, c) = ed.document.find_clip(id).unwrap();
        assert_eq!(c.duration, RationalTime::new(5, 1));
        assert!(ed.undo().unwrap());
        let (_, c) = ed.document.find_clip(id).unwrap();
        assert_eq!(c.duration, RationalTime::new(10, 1), "single undo reverts whole gesture");
        assert_eq!(c.source_in, RationalTime::ZERO);
        assert!(ed.redo().unwrap());
        let (_, c) = ed.document.find_clip(id).unwrap();
        assert_eq!(c.duration, RationalTime::new(5, 1));
    }
}
