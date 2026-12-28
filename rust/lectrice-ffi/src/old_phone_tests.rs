//! A phone of version 0.2.1 (core 0.5.1) gets this version. `tests/data/phone-0.2.1` was written by that core through this crate, with
//! [`crate::test_phone`]'s book and voice: two books, one of them begun, renamed and with a note; its first three clips and a voice sample; a
//! finished audiobook of some sentences; one of the whole book that was cut off after its first part; and a book that waits for its PDF.

use std::fs;
use std::path::Path;
use std::sync::Arc;

use tempfile::TempDir;

use crate::test_phone::{CLIP_MS, InventedEncoder, InventedVoice, VOICE, id, open, wait_until};
use crate::{AudioExportRecord, ExportStatusRecord, LectriceCore, PauseReasonRecord, PauseStyleRecord, ReadAloudRecord, SpeakArgs, SpokenAudio};

const FILES: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/tests/data/phone-0.2.1");
/// The folder of the app, which stands in the records of the audiobooks.
const FOLDER: &str = "@PHONE@";
const PCM_BYTES_OF_A_CLIP: u64 = 2 * 8 * CLIP_MS as u64;
/// Of the audiobook of 84 sentences that was cut off. More were made by then, but the next part wasn't finished.
const IN_THE_FINISHED_PART: u32 = 62;

fn old_phone() -> TempDir {
    let phone = tempfile::tempdir().unwrap();
    copy(Path::new(FILES), phone.path(), phone.path());
    phone
}

fn copy(from: &Path, to: &Path, phone: &Path) {
    fs::create_dir_all(to).unwrap();
    for entry in fs::read_dir(from).unwrap().map(Result::unwrap) {
        let target = to.join(entry.file_name());
        if entry.file_type().unwrap().is_dir() {
            copy(&entry.path(), &target, phone);
        } else if target.extension().is_some_and(|extension| extension == "json") {
            fs::write(target, fs::read_to_string(entry.path()).unwrap().replace(FOLDER, &phone.display().to_string())).unwrap();
        } else {
            fs::copy(entry.path(), target).unwrap();
        }
    }
}

fn speak(core: &LectriceCore, sentence_id: u32) -> SpokenAudio {
    let read_aloud = ReadAloudRecord { skipped_blocks: false, footnotes: false };
    let args =
        SpeakArgs { document_id: id("5e"), sentence_id, voice_id: VOICE.into(), rate: 1.0, read_aloud, pauses: PauseStyleRecord::Short, plan_ahead: false };
    core.speak_sentence(args).unwrap()
}

fn unfinished(core: &LectriceCore) -> AudioExportRecord {
    core.list_all_exports().unwrap().into_iter().find(|export| export.range_from.is_none()).unwrap()
}

#[test]
fn its_library_is_there_and_each_book_is_counted_when_it_is_asked_for() {
    let phone = old_phone();
    let core = open(phone.path());

    let books = core.list_recent(10, 0).unwrap().items;
    assert_eq!((books.len(), core.list_damaged().unwrap().len(), core.count_waiting().unwrap()), (2, 0, 1));
    assert!(books.iter().all(|book| book.reading.is_none()), "nobody has counted them");
    assert!(core.list_corrections().unwrap().iter().all(|entry| entry.on));

    let begun = core.document_overview(id("5e")).unwrap();
    assert_eq!((begun.summary.title.as_str(), begun.summary.last_sentence_id, begun.is_outdated), ("Harbour notes", Some(2), false));
    assert_eq!(core.list_bookmarks(id("5e")).unwrap()[0].note.as_deref(), Some("Ask about the ninth"));
    let left = begun.summary.reading.unwrap();
    assert!(!left.is_finished && left.left.text.chars > 10_000 && left.left.cues.chars > 0);

    let again = open(phone.path());
    let counted: Vec<bool> =
        [id("5e"), id("7a")].iter().map(|id| again.list_recent(10, 0).unwrap().items.iter().find(|book| book.id == *id).unwrap().reading.is_some()).collect();
    assert_eq!(counted, [true, false], "kept, and only for the book that was asked for");
}

#[test]
fn its_clips_are_heard_and_only_a_sentence_with_other_words_is_made_anew() {
    let phone = old_phone();
    let core = open(phone.path());
    let voice = Arc::new(InventedVoice::default());
    core.use_engine(voice.clone());

    let clips = [0, 2].map(|sentence| speak(&core, sentence));
    core.speak_voice_sample(VOICE.into(), None, None).unwrap();
    assert!(clips.iter().all(|clip| (clip.duration_ms, clip.pause_ms) == (CLIP_MS, 0)));
    assert!(voice.said().is_empty(), "{:?}", voice.said());

    speak(&core, 1);
    assert_eq!(voice.said(), ["Doctor Smith counted the boats."]);
    core.switch_correction("titles".into(), false).unwrap();
    speak(&core, 1);
    assert_eq!(voice.said().len(), 1, "the old clip is there again");
}

#[test]
fn its_audiobook_that_was_cut_off_goes_on_after_its_finished_part_and_as_it_began() {
    let phone = old_phone();
    let core = open(phone.path());
    let finished = core.list_all_exports().unwrap().into_iter().find(|export| export.status == ExportStatusRecord::Done).unwrap();
    assert!(Path::new(&finished.file_path.unwrap()).is_file());
    let paused = unfinished(&core);
    assert_eq!((paused.status, paused.paused_by), (ExportStatusRecord::Paused, Some(PauseReasonRecord::System)));
    assert_eq!((paused.parts_done, paused.sentences_total, paused.sentences_left_out), (1, 84, 0));

    let (voice, encoder) = (Arc::new(InventedVoice::default()), Arc::new(InventedEncoder::default()));
    core.set_encoder_sink(encoder.clone());
    core.use_engine(voice.clone());
    core.resume_exports().unwrap();

    wait_until("the audiobook is done", || unfinished(&core).status == ExportStatusRecord::Done);
    let rest = paused.sentences_total - IN_THE_FINISHED_PART;
    assert_eq!(voice.said().len(), rest as usize);
    assert_eq!(*encoder.pcm_bytes.lock().unwrap(), u64::from(rest) * PCM_BYTES_OF_A_CLIP, "no pauses were added");
}
