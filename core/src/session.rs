//! ProjectSession: single source of truth (docs/ARCHITECTURE-SESSION.md).
//!
//! Document state and playback state are separated: edits produce a new
//! immutable `Arc<Document>` snapshot and a derived immutable
//! `Arc<PlaybackPlan>`. `revision` counts document changes,
//! `persisted_revision` the last saved revision, `playback_generation`
//! invalidates stale playback requests/frames and only advances when the
//! playback plan actually changes.

use std::sync::Arc;

use crate::command::{Command, EditError, Editor};
use crate::document::{ClipId, Document, TrackKind};
use crate::time::RationalTime;

/// One playable segment of the primary video track, in timeline order.
#[derive(Clone, Debug, PartialEq)]
pub struct PlaybackSegment {
    pub clip_id: ClipId,
    pub source_uri: String,
    pub timeline_start: RationalTime,
    pub source_in: RationalTime,
    pub duration: RationalTime,
    /// True when this segment continues the previous segment's source range
    /// without interruption (e.g. after a split with no content change).
    /// Playback backends must reuse the decoder across such boundaries.
    pub continuous_from_prev: bool,
}

impl PlaybackSegment {
    pub fn timeline_end(&self) -> RationalTime {
        self.timeline_start + self.duration
    }
    pub fn source_out(&self) -> RationalTime {
        self.source_in + self.duration
    }
}

/// Immutable plan derived from the document; preview and export share it.
#[derive(Clone, Debug, PartialEq)]
pub struct PlaybackPlan {
    pub generation: u64,
    pub segments: Vec<PlaybackSegment>,
    pub duration: RationalTime,
}

impl PlaybackPlan {
    fn derive(document: &Document, generation: u64) -> Self {
        let mut segments: Vec<PlaybackSegment> = Vec::new();
        if let Some(track) = document.tracks.iter().find(|t| t.kind == TrackKind::Video) {
            let mut clips: Vec<_> = track.clips.iter().collect();
            clips.sort_by_key(|c| c.start);
            for clip in clips {
                let continuous = segments.last().map_or(false, |prev: &PlaybackSegment| {
                    prev.source_uri == clip.source_uri
                        && prev.timeline_end() == clip.start
                        && prev.source_out() == clip.source_in
                });
                segments.push(PlaybackSegment {
                    clip_id: clip.id,
                    source_uri: clip.source_uri.clone(),
                    timeline_start: clip.start,
                    source_in: clip.source_in,
                    duration: clip.duration,
                    continuous_from_prev: continuous,
                });
            }
        }
        let duration = segments
            .iter()
            .map(|s| s.timeline_end())
            .max()
            .unwrap_or(RationalTime::ZERO);
        Self { generation, segments, duration }
    }

    /// Segments with continuous ranges merged — what a decoder actually
    /// needs to play. A split without content change yields one range.
    pub fn merged_ranges(&self) -> Vec<(String, RationalTime, RationalTime)> {
        let mut out: Vec<(String, RationalTime, RationalTime)> = Vec::new();
        for seg in &self.segments {
            if seg.continuous_from_prev {
                if let Some(last) = out.last_mut() {
                    last.2 = last.2 + seg.duration;
                    continue;
                }
            }
            out.push((seg.source_uri.clone(), seg.source_in, seg.duration));
        }
        out
    }

    pub fn segment_at(&self, t: RationalTime) -> Option<&PlaybackSegment> {
        self.segments
            .iter()
            .find(|s| t >= s.timeline_start && t < s.timeline_end())
    }
}

pub struct ProjectSession {
    editor: Editor,
    document: Arc<Document>,
    revision: u64,
    persisted_revision: u64,
    playback_generation: u64,
    playback_plan: Arc<PlaybackPlan>,
}

impl ProjectSession {
    pub fn new(document: Document) -> Self {
        let plan = PlaybackPlan::derive(&document, 0);
        Self {
            document: Arc::new(document.clone()),
            editor: Editor::new(document),
            revision: 0,
            persisted_revision: 0,
            playback_generation: 0,
            playback_plan: Arc::new(plan),
        }
    }

    pub fn document(&self) -> Arc<Document> {
        Arc::clone(&self.document)
    }

    pub fn playback_plan(&self) -> Arc<PlaybackPlan> {
        Arc::clone(&self.playback_plan)
    }

    pub fn revision(&self) -> u64 {
        self.revision
    }

    pub fn persisted_revision(&self) -> u64 {
        self.persisted_revision
    }

    pub fn playback_generation(&self) -> u64 {
        self.playback_generation
    }

    pub fn is_dirty(&self) -> bool {
        self.revision != self.persisted_revision
    }

    pub fn mark_saved(&mut self) {
        self.persisted_revision = self.revision;
    }

    pub fn apply(&mut self, cmd: Command) -> Result<(), EditError> {
        self.editor.apply(cmd)?;
        self.after_change();
        Ok(())
    }

    pub fn begin_gesture(&mut self) {
        self.editor.begin_gesture();
    }

    pub fn end_gesture(&mut self) {
        self.editor.end_gesture();
    }

    pub fn undo(&mut self) -> Result<bool, EditError> {
        let done = self.editor.undo()?;
        if done {
            self.after_change();
        }
        Ok(done)
    }

    pub fn redo(&mut self) -> Result<bool, EditError> {
        let done = self.editor.redo()?;
        if done {
            self.after_change();
        }
        Ok(done)
    }

    fn after_change(&mut self) {
        self.revision += 1;
        self.document = Arc::new(self.editor.document.clone());
        let new_plan = PlaybackPlan::derive(&self.document, self.playback_generation + 1);
        // Generation advances only when playable content actually changes.
        let content_changed = new_plan.segments != self.playback_plan.segments
            || new_plan.duration != self.playback_plan.duration;
        if content_changed {
            self.playback_generation += 1;
            self.playback_plan = Arc::new(PlaybackPlan {
                generation: self.playback_generation,
                ..new_plan
            });
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::document::Clip;

    fn clip(id: u64, start: i64, dur: i64) -> Clip {
        Clip {
            id,
            source_uri: "content://video/1".into(),
            start: RationalTime::new(start, 1),
            source_in: RationalTime::ZERO,
            duration: RationalTime::new(dur, 1),
        }
    }

    #[test]
    fn revisions_and_dirty_tracking() {
        let mut s = ProjectSession::new(Document::new("t", 30, 1));
        assert_eq!(s.revision(), 0);
        assert!(!s.is_dirty());
        s.apply(Command::AddClip { track: 1, clip: clip(1, 0, 10) }).unwrap();
        assert_eq!(s.revision(), 1);
        assert!(s.is_dirty());
        s.mark_saved();
        assert!(!s.is_dirty());
        assert_eq!(s.persisted_revision(), 1);
        s.undo().unwrap();
        assert_eq!(s.revision(), 2);
        assert!(s.is_dirty());
    }

    #[test]
    fn snapshot_arc_is_immutable() {
        let mut s = ProjectSession::new(Document::new("t", 30, 1));
        let before = s.document();
        s.apply(Command::AddClip { track: 1, clip: clip(1, 0, 10) }).unwrap();
        assert_eq!(before.tracks[0].clips.len(), 0, "old snapshot must not change");
        assert_eq!(s.document().tracks[0].clips.len(), 1);
    }

    #[test]
    fn split_without_content_change_is_continuous() {
        let mut s = ProjectSession::new(Document::new("t", 30, 1));
        s.apply(Command::AddClip { track: 1, clip: clip(1, 0, 10) }).unwrap();
        let gen_before = s.playback_generation();
        s.apply(Command::SplitClip {
            clip: 1,
            at: RationalTime::new(4, 1),
            right_id: None,
        })
        .unwrap();
        let plan = s.playback_plan();
        assert_eq!(plan.segments.len(), 2);
        assert!(plan.segments[1].continuous_from_prev, "split must preserve continuous decoding");
        // Decoder sees one uninterrupted 10s range.
        let ranges = plan.merged_ranges();
        assert_eq!(ranges.len(), 1);
        assert_eq!(ranges[0].2, RationalTime::new(10, 1));
        assert_eq!(plan.duration, RationalTime::new(10, 1));
        assert!(s.playback_generation() > gen_before);
        // Undo restores single segment.
        s.undo().unwrap();
        assert_eq!(s.playback_plan().segments.len(), 1);
    }

    #[test]
    fn generation_only_on_plan_change() {
        let mut s = ProjectSession::new(Document::new("t", 30, 1));
        s.apply(Command::AddClip { track: 1, clip: clip(1, 0, 10) }).unwrap();
        let gen = s.playback_generation();
        // Failed command: no revision, no generation change.
        assert!(s.apply(Command::RemoveClip { clip: 999 }).is_err());
        assert_eq!(s.playback_generation(), gen);
        assert_eq!(s.revision(), 1);
        // Undo with empty history after exhausting: no change.
        s.undo().unwrap();
        let (rev, gen) = (s.revision(), s.playback_generation());
        assert!(!s.undo().unwrap());
        assert_eq!(s.revision(), rev);
        assert_eq!(s.playback_generation(), gen);
    }
}
