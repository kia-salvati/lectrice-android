//! What Kotlin asks of the voice: pauses, samples, corrected words, audiobooks.

use std::path::Path;
use std::sync::Arc;

use lectrice_domain::{ErrorName, PauseKind, PauseStyle};
use tempfile::TempDir;

use crate::test_phone::{CLIP_MS, InventedComputer, InventedEncoder, InventedVoice, VOICE, id, open, save_book, wait_until};
use crate::{
    AudioExportRecord, CancelSignal, CoreError, EngineStatus, ExportRequest, ExportStatusRecord, HelperStateRecord, LectriceCore, PauseReasonRecord,
    PauseStyleRecord, ReadAloudRecord, SpeakArgs, SpokenAudio,
};

const STYLES: [PauseStyleRecord; 3] = [PauseStyleRecord::Short, PauseStyleRecord::Natural, PauseStyleRecord::Long];
const TEXT_ONLY: ReadAloudRecord = ReadAloudRecord { skipped_blocks: false, footnotes: false };
const TITLE: u32 = 0;
const DOCTOR: u32 = 1;

struct Phone {
    core: Arc<LectriceCore>,
    voice: Arc<InventedVoice>,
    folder: TempDir,
}

fn phone() -> Phone {
    let folder = tempfile::tempdir().unwrap();
    save_book(folder.path(), &id("5e"), "The Quay");
    let (core, voice) = (open(folder.path()), Arc::new(InventedVoice::default()));
    core.use_engine(voice.clone());
    Phone { core, voice, folder }
}

impl Phone {
    fn speak(&self, sentence_id: u32, pauses: PauseStyleRecord, rate: f32) -> SpokenAudio {
        let args = SpeakArgs { document_id: id("5e"), sentence_id, voice_id: VOICE.into(), rate, read_aloud: TEXT_ONLY, pauses, plan_ahead: false };
        self.core.speak_sentence(args).unwrap()
    }

    /// The first four sentences that are read.
    fn request(&self, pauses: PauseStyleRecord) -> ExportRequest {
        ExportRequest {
            document_id: id("5e"),
            voice_id: VOICE.into(),
            read_aloud: TEXT_ONLY,
            pauses,
            speed_percent: 100,
            engine_id: None,
            range_from: Some(0),
            range_to: Some(4),
            range_label: None,
        }
    }

    fn export(&self) -> AudioExportRecord {
        self.core.list_all_exports().unwrap().remove(0)
    }

    fn wait_for(&self, status: ExportStatusRecord) -> AudioExportRecord {
        wait_until("the audiobook's status", || self.export().status == status);
        self.export()
    }
}

#[test]
fn a_clip_ends_with_the_pause_of_the_setting_at_any_speed_and_is_made_once() {
    let phone = phone();
    for (style, rate) in STYLES.into_iter().zip([1.0, 2.0, 1.5]) {
        for (sentence, kind) in [(TITLE, PauseKind::Title), (DOCTOR, PauseKind::Sentence)] {
            let spoken = phone.speak(sentence, style, rate);
            let pause_ms = PauseStyle::from(style).added_ms(kind);
            assert_eq!((spoken.pause_ms, spoken.duration_ms), (pause_ms, CLIP_MS + pause_ms), "{style:?} {kind:?}");
        }
    }
    assert_eq!(phone.voice.said().len(), 2);
}

#[test]
fn a_sample_is_one_sentence_or_a_page_to_hear_the_pauses_on() {
    let phone = phone();
    let sample = |pauses| phone.core.speak_voice_sample(VOICE.into(), pauses, None).unwrap().duration_ms;
    assert_eq!((sample(None), phone.voice.said().len()), (CLIP_MS, 1));
    let [short, natural, long] = STYLES.map(|style| sample(Some(style)));
    assert_eq!(short, 4 * CLIP_MS);
    assert!(short < natural && natural < long);
    assert_eq!(phone.voice.said().len(), 1 + 4, "each sentence once");
}

#[test]
fn a_sample_that_nobody_waits_for_is_given_up() {
    let phone = phone();
    phone.voice.stop_before("When the last boat");
    let cancel = CancelSignal::new();
    let sample = std::thread::spawn({
        let (core, cancel) = (phone.core.clone(), cancel.clone());
        move || core.speak_voice_sample(VOICE.into(), Some(PauseStyleRecord::Long), Some(cancel))
    });
    wait_until("the title is made", || phone.voice.said().len() == 1);
    cancel.cancel();
    wait_until("the call has ended", || sample.is_finished());
    assert!(matches!(sample.join().unwrap(), Err(CoreError::Failed { name, .. }) if name == "RequestCancelled"));
    phone.voice.go_on();
}

#[test]
fn a_switched_correction_counts_from_the_next_sentence_and_after_the_voice_was_loaded_anew() {
    let phone = phone();
    phone.speak(DOCTOR, PauseStyleRecord::Short, 1.0);
    phone.core.switch_correction("titles".into(), false).unwrap();
    phone.speak(DOCTOR, PauseStyleRecord::Short, 1.0);
    assert_eq!(phone.voice.said(), ["Doctor Smith counted the boats.", "Dr. Smith counted the boats."]);

    let is_on = |core: &LectriceCore| core.list_corrections().unwrap().iter().find(|entry| entry.id == "titles").unwrap().on;
    phone.core.use_engine(phone.voice.clone());
    assert!(!is_on(&phone.core));
    assert!(!is_on(&open(phone.folder.path())));
}

#[test]
fn an_audiobook_has_the_pauses_it_is_started_with_and_its_estimate_counts_them() {
    let made = STYLES.map(|style| {
        let (phone, encoder) = (phone(), Arc::new(InventedEncoder::default()));
        phone.core.set_encoder_sink(encoder.clone());
        let estimate = phone.core.estimate_export(phone.request(style)).unwrap().audio_ms_1x;
        phone.core.start_export(phone.request(style)).unwrap();
        phone.wait_for(ExportStatusRecord::Done);
        (estimate, *encoder.pcm_bytes.lock().unwrap())
    });
    let [short, natural, long] = made;
    assert_eq!(short.1, 4 * 2 * 8 * u64::from(CLIP_MS));
    assert!(short.0 < natural.0 && natural.0 < long.0 && short.1 < natural.1 && natural.1 < long.1, "{made:?}");
}

#[test]
fn an_audiobook_says_which_sentences_it_left_out_and_why_it_waits() {
    let phone = phone();
    phone.core.set_encoder_sink(Arc::new(InventedEncoder::default()));
    phone.voice.fail_at("The ninth", ErrorName::SpeechSynthesisFailed);
    phone.core.start_export(phone.request(PauseStyleRecord::Short)).unwrap();
    let done = phone.wait_for(ExportStatusRecord::Done);
    assert_eq!((done.sentences_left_out, done.error_name), (1, None));
    phone.core.delete_export(done.id).unwrap();

    phone.voice.fail_at("The ninth", ErrorName::SpeechEngineUnavailable);
    phone.core.start_export(phone.request(PauseStyleRecord::Natural)).unwrap();
    let paused = phone.wait_for(ExportStatusRecord::Paused);
    assert_eq!((paused.paused_by, paused.error_name.as_deref()), (Some(PauseReasonRecord::EngineSwitch), Some("SpeechEngineUnavailable")));

    phone.voice.get_well();
    phone.core.resume_exports().unwrap();
    assert_eq!(phone.wait_for(ExportStatusRecord::Done).error_name, None);
}

/// Its voice model was deleted, or there is too little memory for one: nothing is made then, but the listener still decides what becomes of an
/// audiobook that is half made.
#[test]
fn an_audiobook_is_paused_and_cancelled_also_without_a_voice() {
    let phone = phone();
    phone.core.set_encoder_sink(Arc::new(InventedEncoder::default()));
    // The whole book, which has several parts.
    let whole_book = ExportRequest { range_from: None, range_to: None, ..phone.request(PauseStyleRecord::Short) };
    phone.voice.stop_before("Boat 39");
    let id = phone.core.start_export(whole_book.clone()).unwrap().id;
    wait_until("a sentence near the end", || phone.voice.said().iter().any(|text| text.starts_with("Boat 38")));
    let parts = phone.folder.path().join("data/exports/parts").join(&id);
    let has_parts = || parts.read_dir().is_ok_and(|mut files| files.next().is_some());
    phone.core.pause_export(id.clone(), PauseReasonRecord::System).unwrap();
    phone.voice.go_on();
    phone.core.unload_engine();
    assert_eq!((phone.export().paused_by, has_parts()), (Some(PauseReasonRecord::System), true));

    let paused = phone.core.pause_export(id.clone(), PauseReasonRecord::User).unwrap();
    assert_eq!(paused.paused_by, Some(PauseReasonRecord::User));
    assert_eq!(phone.export().paused_by, Some(PauseReasonRecord::User), "the list says it, too");
    assert!(phone.core.resume_export(id.clone()).is_err(), "nothing could make it");

    phone.core.cancel_export(id.clone()).unwrap();
    assert_eq!((phone.export().status, has_parts()), (ExportStatusRecord::Cancelled, false));
    assert_eq!(phone.core.engine_status(), EngineStatus::Unloaded);
    phone.core.use_engine(phone.voice.clone());
    assert_eq!(phone.export().status, ExportStatusRecord::Cancelled, "a voice that comes back doesn't bring it back");
    phone.core.delete_export(id).unwrap();
    assert!(phone.core.list_all_exports().unwrap().is_empty());

    phone.core.start_export(whole_book).unwrap();
    phone.wait_for(ExportStatusRecord::Done);
}

/// The battery runs empty, or Android ends the app: nobody pauses anything, and the last part is cut off in the middle.
#[test]
fn an_audiobook_goes_on_from_its_finished_parts_after_the_app_was_ended_in_the_middle_of_one() {
    let phone = phone();
    phone.core.set_encoder_sink(Arc::new(InventedEncoder::default()));
    let whole_book = ExportRequest { range_from: None, range_to: None, ..phone.request(PauseStyleRecord::Short) };
    phone.voice.stop_before("Boat 39");
    let id = phone.core.start_export(whole_book).unwrap().id;
    wait_until("a sentence near the end", || phone.voice.said().iter().any(|text| text.starts_with("Boat 38")));
    let running = phone.wait_for(ExportStatusRecord::Running);
    assert!(running.parts_done >= 1 && running.parts_done < running.parts_total, "{running:?}");

    // What is on the disk in this moment, and the open file with half a frame at its end.
    let after = tempfile::tempdir().unwrap();
    let (data, left) = (phone.folder.path().join("data"), after.path().join("data"));
    copy_folder(&data, &left);
    phone.voice.go_on();
    phone.wait_for(ExportStatusRecord::Done);
    let Phone { core, folder, .. } = phone;
    drop(core);
    std::fs::remove_dir_all(&data).unwrap();
    std::fs::rename(&left, &data).unwrap();
    let parts = data.join("exports/parts").join(&id);
    let cut_off = parts.join(format!(".partial-part-{:04}.aac", running.parts_done));
    std::fs::write(&cut_off, [0xff, 0xf1, 0x58]).unwrap();
    assert!(!folder.path().join("cache").exists(), "no clip is kept that would hide a part that is made again");

    let (core, voice) = (open(folder.path()), Arc::new(InventedVoice::default()));
    core.set_encoder_sink(Arc::new(InventedEncoder::default()));
    core.use_engine(voice.clone());
    let phone = Phone { core, voice, folder };
    let paused = phone.export();
    assert_eq!((paused.status, paused.paused_by), (ExportStatusRecord::Paused, Some(PauseReasonRecord::System)), "it waits for the app");
    assert_eq!(paused.parts_done, running.parts_done);

    phone.core.resume_export(id).unwrap();
    let done = phone.wait_for(ExportStatusRecord::Done);
    let file = std::fs::read(done.file_path.unwrap()).unwrap();
    assert!(file.starts_with("a part".repeat(running.parts_total as usize).as_bytes()), "every part once, and nothing of the one that was cut off");
    let said = phone.voice.said();
    assert!(!said.iter().any(|text| text.starts_with("Boat 0 ")), "no finished part is made again: {}", said[0]);
    assert!(said.iter().any(|text| text.starts_with("Boat 39")));
}

fn copy_folder(from: &Path, to: &Path) {
    std::fs::create_dir_all(to).unwrap();
    for entry in from.read_dir().unwrap().map(Result::unwrap) {
        let target = to.join(entry.file_name());
        if entry.path().is_dir() {
            copy_folder(&entry.path(), &target);
        } else {
            std::fs::copy(entry.path(), target).unwrap();
        }
    }
}

/// Kotlin stops the reading when no voice works. That would be wrong while a computer speaks: only the sentence that it refuses is left out.
#[test]
fn a_phone_whose_own_voice_does_not_load_lacks_only_the_sentence_that_the_computer_refuses() {
    let phone = phone();
    let computer = InventedComputer::that_refuses("The ninth");
    phone.voice.fail_at("", ErrorName::SpeechEngineUnavailable);
    phone.core.use_engine_and_computer(phone.voice.clone(), Some(computer.clone()));
    assert!(phone.core.helper_start());
    wait_until("the computer", || phone.core.helper_status().state == HelperStateRecord::Connected);
    let speak = |sentence_id| {
        let args = SpeakArgs {
            document_id: id("5e"),
            sentence_id,
            voice_id: VOICE.into(),
            rate: 1.0,
            read_aloud: TEXT_ONLY,
            pauses: PauseStyleRecord::Short,
            plan_ahead: false,
        };
        phone.core.speak_sentence(args).map(|spoken| spoken.duration_ms).map_err(|CoreError::Failed { name, .. }| name)
    };

    assert_eq!([speak(1), speak(2), speak(4)], [Ok(CLIP_MS), Err("SpeechSynthesisFailed".into()), Ok(CLIP_MS)]);

    computer.go_away();
    wait_until("the loss", || phone.core.helper_status().state == HelperStateRecord::Lost);
    assert_eq!(speak(6), Err("SpeechEngineUnavailable".into()), "now nobody speaks");
}
