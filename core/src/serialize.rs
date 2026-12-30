//! Hand-rolled JSON project serialization (no external deps; offline-safe).
//! Format version 1 mirrors the Kotlin autosave format field names where
//! practical: rational times as {"num":..,"den":..}.

use crate::document::{Clip, Document, Track, TrackKind};
use crate::time::RationalTime;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ParseError(pub String);

fn esc(s: &str, out: &mut String) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
}

fn time_json(t: RationalTime, out: &mut String) {
    out.push_str(&format!("{{\"num\":{},\"den\":{}}}", t.num, t.den));
}

pub fn document_to_json(doc: &Document) -> String {
    let mut s = String::new();
    s.push_str("{\"version\":1,\"name\":");
    esc(&doc.name, &mut s);
    s.push_str(&format!(
        ",\"fpsNum\":{},\"fpsDen\":{},\"nextId\":{},\"tracks\":[",
        doc.fps_num,
        doc.fps_den,
        doc.next_id()
    ));
    for (i, track) in doc.tracks.iter().enumerate() {
        if i > 0 {
            s.push(',');
        }
        let kind = match track.kind {
            TrackKind::Video => "video",
            TrackKind::Audio => "audio",
            TrackKind::Adjustment => "adjustment",
        };
        s.push_str(&format!("{{\"id\":{},\"kind\":\"{}\",\"clips\":[", track.id, kind));
        for (j, clip) in track.clips.iter().enumerate() {
            if j > 0 {
                s.push(',');
            }
            s.push_str(&format!("{{\"id\":{},\"sourceUri\":", clip.id));
            esc(&clip.source_uri, &mut s);
            s.push_str(",\"start\":");
            time_json(clip.start, &mut s);
            s.push_str(",\"sourceIn\":");
            time_json(clip.source_in, &mut s);
            s.push_str(",\"duration\":");
            time_json(clip.duration, &mut s);
            s.push('}');
        }
        s.push_str("]}");
    }
    s.push_str("]}");
    s
}

// --- Minimal JSON parser (objects, arrays, strings, numbers, literals) ---

#[derive(Clone, Debug, PartialEq)]
pub enum Json {
    Null,
    Bool(bool),
    Num(i64),
    Str(String),
    Arr(Vec<Json>),
    Obj(Vec<(String, Json)>),
}

impl Json {
    pub fn get(&self, key: &str) -> Option<&Json> {
        match self {
            Json::Obj(pairs) => pairs.iter().find(|(k, _)| k == key).map(|(_, v)| v),
            _ => None,
        }
    }
    pub fn as_i64(&self) -> Option<i64> {
        match self {
            Json::Num(n) => Some(*n),
            _ => None,
        }
    }
    pub fn as_str(&self) -> Option<&str> {
        match self {
            Json::Str(s) => Some(s),
            _ => None,
        }
    }
    pub fn as_arr(&self) -> Option<&[Json]> {
        match self {
            Json::Arr(a) => Some(a),
            _ => None,
        }
    }
}

struct Parser<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> Parser<'a> {
    fn err(&self, msg: &str) -> ParseError {
        ParseError(format!("{} at byte {}", msg, self.pos))
    }
    fn ws(&mut self) {
        while self.pos < self.bytes.len() && self.bytes[self.pos].is_ascii_whitespace() {
            self.pos += 1;
        }
    }
    fn peek(&mut self) -> Result<u8, ParseError> {
        self.ws();
        self.bytes.get(self.pos).copied().ok_or_else(|| self.err("unexpected end"))
    }
    fn expect(&mut self, b: u8) -> Result<(), ParseError> {
        if self.peek()? == b {
            self.pos += 1;
            Ok(())
        } else {
            Err(self.err("unexpected character"))
        }
    }
    fn value(&mut self) -> Result<Json, ParseError> {
        match self.peek()? {
            b'{' => {
                self.pos += 1;
                let mut pairs = Vec::new();
                if self.peek()? == b'}' {
                    self.pos += 1;
                    return Ok(Json::Obj(pairs));
                }
                loop {
                    let key = match self.value()? {
                        Json::Str(s) => s,
                        _ => return Err(self.err("object key must be string")),
                    };
                    self.expect(b':')?;
                    let val = self.value()?;
                    pairs.push((key, val));
                    match self.peek()? {
                        b',' => self.pos += 1,
                        b'}' => {
                            self.pos += 1;
                            return Ok(Json::Obj(pairs));
                        }
                        _ => return Err(self.err("expected , or }")),
                    }
                }
            }
            b'[' => {
                self.pos += 1;
                let mut items = Vec::new();
                if self.peek()? == b']' {
                    self.pos += 1;
                    return Ok(Json::Arr(items));
                }
                loop {
                    items.push(self.value()?);
                    match self.peek()? {
                        b',' => self.pos += 1,
                        b']' => {
                            self.pos += 1;
                            return Ok(Json::Arr(items));
                        }
                        _ => return Err(self.err("expected , or ]")),
                    }
                }
            }
            b'"' => Ok(Json::Str(self.string()?)),
            b't' => self.literal("true", Json::Bool(true)),
            b'f' => self.literal("false", Json::Bool(false)),
            b'n' => self.literal("null", Json::Null),
            _ => self.number(),
        }
    }
    fn literal(&mut self, word: &str, val: Json) -> Result<Json, ParseError> {
        if self.bytes[self.pos..].starts_with(word.as_bytes()) {
            self.pos += word.len();
            Ok(val)
        } else {
            Err(self.err("bad literal"))
        }
    }
    fn number(&mut self) -> Result<Json, ParseError> {
        let start = self.pos;
        if self.pos < self.bytes.len() && self.bytes[self.pos] == b'-' {
            self.pos += 1;
        }
        while self.pos < self.bytes.len() && self.bytes[self.pos].is_ascii_digit() {
            self.pos += 1;
        }
        // Project format uses integers only; reject fractions/exponents.
        if self.pos < self.bytes.len() && matches!(self.bytes[self.pos], b'.' | b'e' | b'E') {
            return Err(self.err("non-integer number not supported in project format"));
        }
        let text = std::str::from_utf8(&self.bytes[start..self.pos]).unwrap_or("");
        text.parse::<i64>().map(Json::Num).map_err(|_| self.err("bad number"))
    }
    fn string(&mut self) -> Result<String, ParseError> {
        self.expect(b'"')?;
        let mut out = String::new();
        loop {
            let b = *self.bytes.get(self.pos).ok_or_else(|| self.err("unterminated string"))?;
            self.pos += 1;
            match b {
                b'"' => return Ok(out),
                b'\\' => {
                    let e = *self.bytes.get(self.pos).ok_or_else(|| self.err("bad escape"))?;
                    self.pos += 1;
                    match e {
                        b'"' => out.push('"'),
                        b'\\' => out.push('\\'),
                        b'/' => out.push('/'),
                        b'n' => out.push('\n'),
                        b'r' => out.push('\r'),
                        b't' => out.push('\t'),
                        b'b' => out.push('\u{0008}'),
                        b'f' => out.push('\u{000C}'),
                        b'u' => {
                            let hex = self.bytes.get(self.pos..self.pos + 4)
                                .ok_or_else(|| self.err("bad \\u escape"))?;
                            let hex = std::str::from_utf8(hex).map_err(|_| self.err("bad \\u"))?;
                            let code = u32::from_str_radix(hex, 16)
                                .map_err(|_| self.err("bad \\u"))?;
                            self.pos += 4;
                            // Surrogate pairs: combine if followed by \uDC00-\uDFFF.
                            if (0xD800..0xDC00).contains(&code)
                                && self.bytes.get(self.pos..self.pos + 2) == Some(b"\\u")
                            {
                                let hex2 = std::str::from_utf8(
                                    self.bytes.get(self.pos + 2..self.pos + 6)
                                        .ok_or_else(|| self.err("bad surrogate"))?,
                                )
                                .map_err(|_| self.err("bad surrogate"))?;
                                let low = u32::from_str_radix(hex2, 16)
                                    .map_err(|_| self.err("bad surrogate"))?;
                                if (0xDC00..0xE000).contains(&low) {
                                    self.pos += 6;
                                    let c = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00);
                                    out.push(char::from_u32(c).ok_or_else(|| self.err("bad char"))?);
                                    continue;
                                }
                            }
                            out.push(char::from_u32(code).ok_or_else(|| self.err("bad char"))?);
                        }
                        _ => return Err(self.err("unknown escape")),
                    }
                }
                _ => {
                    // Reassemble UTF-8: back up one byte and decode a char.
                    self.pos -= 1;
                    let rest = &self.bytes[self.pos..];
                    let s = std::str::from_utf8(rest).map_err(|_| self.err("invalid utf-8"))?;
                    let c = s.chars().next().ok_or_else(|| self.err("invalid utf-8"))?;
                    out.push(c);
                    self.pos += c.len_utf8();
                }
            }
        }
    }
}

fn parse_time(v: &Json) -> Result<RationalTime, ParseError> {
    let num = v.get("num").and_then(Json::as_i64)
        .ok_or_else(|| ParseError("time.num missing".into()))?;
    let den = v.get("den").and_then(Json::as_i64)
        .ok_or_else(|| ParseError("time.den missing".into()))?;
    if den == 0 {
        return Err(ParseError("time.den is zero".into()));
    }
    Ok(RationalTime::new(num, den))
}

pub fn document_from_json(text: &str) -> Result<Document, ParseError> {
    let mut parser = Parser { bytes: text.as_bytes(), pos: 0 };
    let root = parser.value()?;
    parser.ws();
    if parser.pos != text.len() {
        return Err(ParseError("trailing data after document".into()));
    }
    let version = root.get("version").and_then(Json::as_i64).unwrap_or(0);
    if version != 1 {
        return Err(ParseError(format!("unsupported project version {}", version)));
    }
    let name = root.get("name").and_then(Json::as_str).unwrap_or("Untitled").to_string();
    let fps_num = root.get("fpsNum").and_then(Json::as_i64).unwrap_or(30);
    let fps_den = root.get("fpsDen").and_then(Json::as_i64).unwrap_or(1);
    let mut doc = Document::new(name, fps_num, fps_den);
    doc.tracks.clear();
    let tracks = root.get("tracks").and_then(Json::as_arr)
        .ok_or_else(|| ParseError("tracks missing".into()))?;
    let mut max_id = 0u64;
    for t in tracks {
        let id = t.get("id").and_then(Json::as_i64)
            .ok_or_else(|| ParseError("track.id missing".into()))? as u64;
        let kind = match t.get("kind").and_then(Json::as_str) {
            Some("audio") => TrackKind::Audio,
            Some("adjustment") => TrackKind::Adjustment,
            _ => TrackKind::Video,
        };
        let mut clips = Vec::new();
        for c in t.get("clips").and_then(Json::as_arr).unwrap_or(&[]) {
            let clip_id = c.get("id").and_then(Json::as_i64)
                .ok_or_else(|| ParseError("clip.id missing".into()))? as u64;
            max_id = max_id.max(clip_id);
            clips.push(Clip {
                id: clip_id,
                source_uri: c.get("sourceUri").and_then(Json::as_str).unwrap_or("").to_string(),
                start: parse_time(c.get("start").ok_or_else(|| ParseError("clip.start missing".into()))?)?,
                source_in: parse_time(c.get("sourceIn").ok_or_else(|| ParseError("clip.sourceIn missing".into()))?)?,
                duration: parse_time(c.get("duration").ok_or_else(|| ParseError("clip.duration missing".into()))?)?,
            });
        }
        clips.sort_by_key(|c| c.start);
        doc.tracks.push(Track { id, kind, clips });
    }
    // Normalize older projects (pre-multitrack): guarantee V2/V1/A1 exist.
    for (id, kind) in [(3, TrackKind::Video), (1, TrackKind::Video), (2, TrackKind::Audio)] {
        if !doc.tracks.iter().any(|t| t.id == id) {
            doc.tracks.push(Track { id, kind, clips: vec![] });
        }
    }
    doc.tracks.sort_by_key(|t| match t.id { 3 => 0, 1 => 1, 2 => 2, other => 3 + other });
    let stored_next = root.get("nextId").and_then(Json::as_i64).unwrap_or(0) as u64;
    doc.set_next_id(stored_next.max(max_id + 1).max(100));
    Ok(doc)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::command::{Command, Editor};

    #[test]
    fn roundtrip_document() {
        let mut ed = Editor::new(Document::new("My \"film\" \\ test\nline", 24000, 1001));
        ed.apply(Command::AddClip {
            track: 1,
            clip: Clip {
                id: 7,
                source_uri: "content://media/external/video/42?x=\"y\"".into(),
                start: RationalTime::new(1, 2),
                source_in: RationalTime::new(3, 1),
                duration: RationalTime::new(10, 1),
            },
        })
        .unwrap();
        ed.apply(Command::SplitClip { clip: 7, at: RationalTime::new(9, 2), right_id: None }).unwrap();
        let json = document_to_json(&ed.document);
        let back = document_from_json(&json).unwrap();
        assert_eq!(back, ed.document);
        assert_eq!(back.duration(), RationalTime::new(21, 2));
    }

    #[test]
    fn rejects_bad_input() {
        assert!(document_from_json("not json").is_err());
        assert!(document_from_json("{\"version\":99,\"tracks\":[]}").is_err());
        assert!(document_from_json("{\"version\":1,\"tracks\":[]} trailing").is_err());
        assert!(document_from_json(
            "{\"version\":1,\"tracks\":[{\"id\":1,\"kind\":\"video\",\"clips\":[{\"id\":1,\"sourceUri\":\"x\",\"start\":{\"num\":0,\"den\":0},\"sourceIn\":{\"num\":0,\"den\":1},\"duration\":{\"num\":1,\"den\":1}}]}]}"
        )
        .is_err());
    }

    #[test]
    fn unicode_uri_roundtrip() {
        let mut doc = Document::new("चित्र 🎬", 30, 1);
        doc.tracks[0].clips.push(Clip {
            id: 1,
            source_uri: "content://x/वीडियो.mp4".into(),
            start: RationalTime::ZERO,
            source_in: RationalTime::ZERO,
            duration: RationalTime::new(5, 1),
        });
        let back = document_from_json(&document_to_json(&doc)).unwrap();
        assert_eq!(back, doc);
    }
}

/// Parse any JSON value (used by the JNI command channel).
pub fn parse_json_value(text: &str) -> Result<Json, ParseError> {
    let mut parser = Parser { bytes: text.as_bytes(), pos: 0 };
    let v = parser.value()?;
    parser.ws();
    if parser.pos != text.len() {
        return Err(ParseError("trailing data".into()));
    }
    Ok(v)
}

/// JSON-escape a string (including quotes) for embedding in hand-built JSON.
pub fn json_string(s: &str) -> String {
    let mut out = String::new();
    esc(s, &mut out);
    out
}
