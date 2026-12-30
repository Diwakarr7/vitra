//! Document model: everything is a composition; clips live on tracks.

use crate::time::RationalTime;

pub type ClipId = u64;
pub type TrackId = u64;

#[derive(Clone, Debug, PartialEq)]
pub struct Clip {
    pub id: ClipId,
    pub source_uri: String,
    /// Position on the timeline.
    pub start: RationalTime,
    /// In-point within the source.
    pub source_in: RationalTime,
    pub duration: RationalTime,
}

impl Clip {
    pub fn end(&self) -> RationalTime {
        self.start + self.duration
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TrackKind {
    Video,
    Audio,
    Adjustment,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Track {
    pub id: TrackId,
    pub kind: TrackKind,
    pub clips: Vec<Clip>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Document {
    pub name: String,
    pub fps_num: i64,
    pub fps_den: i64,
    pub tracks: Vec<Track>,
    next_id: u64,
}

impl Document {
    pub fn new(name: impl Into<String>, fps_num: i64, fps_den: i64) -> Self {
        Self {
            name: name.into(),
            fps_num,
            fps_den,
            // Track order is z-order: V2 (id 3) composites over V1 (id 1);
            // A1 (id 2) is the audio track. Ids are stable across versions.
            tracks: vec![
                Track { id: 3, kind: TrackKind::Video, clips: vec![] },
                Track { id: 1, kind: TrackKind::Video, clips: vec![] },
                Track { id: 2, kind: TrackKind::Audio, clips: vec![] },
            ],
            next_id: 100,
        }
    }

    pub fn next_id(&self) -> u64 {
        self.next_id
    }

    pub fn set_next_id(&mut self, next: u64) {
        self.next_id = next;
    }

    pub fn alloc_id(&mut self) -> u64 {
        let id = self.next_id;
        self.next_id += 1;
        id
    }

    pub fn track_mut(&mut self, id: TrackId) -> Option<&mut Track> {
        self.tracks.iter_mut().find(|t| t.id == id)
    }

    pub fn find_clip(&self, id: ClipId) -> Option<(TrackId, &Clip)> {
        self.tracks
            .iter()
            .find_map(|t| t.clips.iter().find(|c| c.id == id).map(|c| (t.id, c)))
    }

    pub fn duration(&self) -> RationalTime {
        self.tracks
            .iter()
            .flat_map(|t| t.clips.iter().map(|c| c.end()))
            .max()
            .unwrap_or(RationalTime::ZERO)
    }
}
