//! JNI bridge: Kotlin `app.vitra.NativeCore` ↔ Rust Editor.
//!
//! Commands and snapshots cross the boundary as JSON strings (same format as
//! project serialization). Every call returns an immutable document snapshot
//! JSON, or "ERROR:<reason>". The Editor lives in a process-wide Mutex;
//! document core remains single-writer.

use std::sync::Mutex;

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

use crate::command::Command;
use crate::session::ProjectSession;
use crate::document::{Clip, Document};
use crate::serialize::{document_from_json, document_to_json, parse_json_value, Json};
use crate::time::RationalTime;

static SESSION: Mutex<Option<ProjectSession>> = Mutex::new(None);

fn with_session(f: impl FnOnce(&mut ProjectSession) -> Result<String, String>) -> String {
    let mut guard = SESSION.lock().unwrap_or_else(|p| p.into_inner());
    let session = guard.get_or_insert_with(|| ProjectSession::new(Document::new("Untitled", 30, 1)));
    match f(session) {
        Ok(s) => s,
        Err(e) => format!("ERROR:{}", e),
    }
}

/// Immutable session snapshot: counters + document + playback plan.
fn snapshot(session: &ProjectSession) -> String {
    let plan = session.playback_plan();
    let mut segs = String::new();
    for (i, seg) in plan.segments.iter().enumerate() {
        if i > 0 { segs.push(','); }
        segs.push_str(&format!(
            "{{\"clipId\":{},\"sourceUri\":{},\"timelineStartMs\":{},\"sourceInMs\":{},\"durationMs\":{},\"continuous\":{}}}",
            seg.clip_id,
            crate::serialize::json_string(&seg.source_uri),
            (seg.timeline_start.as_seconds_f64() * 1000.0).round() as i64,
            (seg.source_in.as_seconds_f64() * 1000.0).round() as i64,
            (seg.duration.as_seconds_f64() * 1000.0).round() as i64,
            seg.continuous_from_prev
        ));
    }
    format!(
        "{{\"revision\":{},\"persistedRevision\":{},\"playbackGeneration\":{},\"document\":{},\"plan\":{{\"generation\":{},\"durationMs\":{},\"segments\":[{}]}}}}",
        session.revision(),
        session.persisted_revision(),
        session.playback_generation(),
        document_to_json(&session.document()),
        plan.generation,
        (plan.duration.as_seconds_f64() * 1000.0).round() as i64,
        segs
    )
}

fn time_from(v: Option<&Json>) -> Result<RationalTime, String> {
    let v = v.ok_or("missing time")?;
    // Accept {"num":..,"den":..} or plain milliseconds number.
    if let Some(ms) = v.as_i64() {
        return Ok(RationalTime::new(ms, 1000));
    }
    let num = v.get("num").and_then(Json::as_i64).ok_or("time.num missing")?;
    let den = v.get("den").and_then(Json::as_i64).ok_or("time.den missing")?;
    if den == 0 {
        return Err("time.den is zero".into());
    }
    Ok(RationalTime::new(num, den))
}

fn command_from_json(text: &str) -> Result<Command, String> {
    let root = parse_json_value(text).map_err(|e| e.0)?;
    let ty = root.get("type").and_then(Json::as_str).ok_or("type missing")?;
    let clip_id = || {
        root.get("clip").and_then(Json::as_i64).map(|v| v as u64).ok_or("clip missing".to_string())
    };
    match ty {
        "add" => {
            let track = root.get("track").and_then(Json::as_i64).unwrap_or(1) as u64;
            let c = root.get("clipData").ok_or("clipData missing")?;
            Ok(Command::AddClip {
                track,
                clip: Clip {
                    id: c.get("id").and_then(Json::as_i64).ok_or("clipData.id missing")? as u64,
                    source_uri: c.get("sourceUri").and_then(Json::as_str).unwrap_or("").to_string(),
                    start: time_from(c.get("start"))?,
                    source_in: time_from(c.get("sourceIn"))?,
                    duration: time_from(c.get("duration"))?,
                },
            })
        }
        "remove" => Ok(Command::RemoveClip { clip: clip_id()? }),
        "move" => Ok(Command::MoveClip {
            clip: clip_id()?,
            new_start: time_from(root.get("newStart"))?,
        }),
        "trim" => Ok(Command::TrimClip {
            clip: clip_id()?,
            new_source_in: time_from(root.get("newSourceIn"))?,
            new_duration: time_from(root.get("newDuration"))?,
        }),
        "split" => Ok(Command::SplitClip {
            clip: clip_id()?,
            at: time_from(root.get("at"))?,
            right_id: root.get("rightId").and_then(Json::as_i64).map(|v| v as u64),
        }),
        other => Err(format!("unknown command type {}", other)),
    }
}

fn to_jstring(env: &mut JNIEnv, s: String) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn from_jstring(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(|js| js.into()).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeReset(
    mut env: JNIEnv,
    _class: JClass,
    name: JString,
) -> jstring {
    let name = from_jstring(&mut env, &name);
    let out = {
        let mut guard = SESSION.lock().unwrap_or_else(|p| p.into_inner());
        *guard = Some(ProjectSession::new(Document::new(name, 30, 1)));
        snapshot(guard.as_ref().unwrap())
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeApply(
    mut env: JNIEnv,
    _class: JClass,
    command_json: JString,
) -> jstring {
    let text = from_jstring(&mut env, &command_json);
    let out = with_session(|editor| {
        let cmd = command_from_json(&text)?;
        editor.apply(cmd).map_err(|e| format!("{:?}", e))?;
        Ok(snapshot(editor))
    });
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeUndo(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let out = with_session(|editor| {
        editor.undo().map_err(|e| format!("{:?}", e))?;
        Ok(snapshot(editor))
    });
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeRedo(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let out = with_session(|editor| {
        editor.redo().map_err(|e| format!("{:?}", e))?;
        Ok(snapshot(editor))
    });
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeSnapshot(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let out = with_session(|editor| Ok(snapshot(editor)));
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeLoad(
    mut env: JNIEnv,
    _class: JClass,
    document_json: JString,
) -> jstring {
    let text = from_jstring(&mut env, &document_json);
    let out = with_session(|editor| {
        let doc = document_from_json(&text).map_err(|e| e.0)?;
        *editor = ProjectSession::new(doc);
        Ok(snapshot(editor))
    });
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeMarkSaved(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let out = with_session(|session| {
        session.mark_saved();
        Ok(snapshot(session))
    });
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeBeginGesture(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let out = with_session(|session| {
        session.begin_gesture();
        Ok(snapshot(session))
    });
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_app_vitra_NativeCore_nativeEndGesture(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let out = with_session(|session| {
        session.end_gesture();
        Ok(snapshot(session))
    });
    to_jstring(&mut env, out)
}
