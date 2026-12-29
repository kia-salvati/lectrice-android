//! What Kotlin asks for one book and for a backup, against a library on disk (invented texts, no PDFium and no voice needed).

use std::ops::Deref;
use std::path::Path;
use std::sync::Arc;

use lectrice_domain::cleaning::CLEANER_VERSION;
use lectrice_domain::document::{Block, BlockKind, Document, DocumentMeta, Sentence};
use lectrice_domain::{Clock, DocumentId, DocumentWriter, FailedUpdate, SentenceId, Timestamp};
use lectrice_ffi::{
    BackupDeviceRecord, BackupPageRecord, BackupSettingsRecord, CancelSignal, CoreConfig, CoreError, CoreResult, CorrectionKindRecord, LectriceCore, LogLevel,
    LogSink, PauseStyleRecord, max_backup_bytes, max_note_chars,
};
use lectrice_infra::{FsDocumentRepository, SystemClock};
use tempfile::TempDir;

const TEXTS: [&str; 4] = ["The café by the quay opens late.", "Gulls wait on its roof.", "A second cafe stands uphill.", "Nobody walks there."];

struct NoLog;

impl LogSink for NoLog {
    fn log(&self, _level: LogLevel, _target: String, _message: String, _fields_json: String) {}
}

fn book_id() -> String {
    "5e".repeat(32)
}

fn save_book(data_dir: &Path) {
    save_book_as(data_dir, u32::MAX, &DocumentMeta::added(SystemClock.now()));
}

fn save_book_as(data_dir: &Path, cleaner_version: u32, meta: &DocumentMeta) {
    save_book_of(data_dir, &book_id(), &TEXTS, cleaner_version, meta);
}

fn save_book_of(data_dir: &Path, id: &str, texts: &[&str], cleaner_version: u32, meta: &DocumentMeta) {
    let id = DocumentId::parse(id).unwrap();
    let sentences = (0u32..).zip(texts).map(|(id, text)| Sentence { id: SentenceId(id), text: (*text).into(), page_index: 1, speech_text: None }).collect();
    let document = Document {
        id,
        title: "The Quay".into(),
        source_file_name: "quay.pdf".into(),
        page_count: 3,
        cleaner_version,
        pages: Vec::new(),
        toc: Vec::new(),
        blocks: vec![Block { id: 0, kind: BlockKind::Paragraph, level: None, page_index: 1, spoken: true, text: None, sentences, cue: None, image: None }],
    };
    FsDocumentRepository::new(data_dir).save(&document, b"%PDF-invented", meta).unwrap();
}

/// The core and its folders, which go with it.
struct Phone {
    core: Arc<LectriceCore>,
    _work: TempDir,
}

impl Deref for Phone {
    type Target = LectriceCore;

    fn deref(&self) -> &LectriceCore {
        &self.core
    }
}

fn phone(has_book: bool) -> Phone {
    phone_with(|data_dir| {
        if has_book {
            save_book(data_dir);
        }
    })
}

fn phone_with(fill: impl FnOnce(&Path)) -> Phone {
    let work = tempfile::tempdir().unwrap();
    let data_dir = work.path().join("data");
    fill(&data_dir);
    let config = CoreConfig {
        data_dir: data_dir.display().to_string(),
        cache_dir: work.path().join("cache").display().to_string(),
        pdfium_library: "unused".into(),
        default_voice: "af_heart".into(),
        read_ahead_minutes: 1,
        keep_minutes_per_document: 2,
        cache_max_mb: 64,
        import_max_mb: 200,
    };
    Phone { core: LectriceCore::new(config, Arc::new(NoLog), Some(Arc::new(NoWorker))).unwrap(), _work: work }
}

struct NoWorker;

impl lectrice_ffi::PdfWorkerHost for NoWorker {
    fn start(&self) -> Option<lectrice_ffi::PdfWorkerPipes> {
        None
    }

    fn stop(&self) {}

    fn room_for_cleaning(&self) -> Option<u64> {
        None
    }
}

fn error_of<T>(result: CoreResult<T>) -> String {
    match result {
        Ok(_) => "none".into(),
        Err(CoreError::Failed { name, .. }) => name,
    }
}

#[test]
fn a_place_that_was_heard_keeps_its_time_and_a_move_takes_it_away() {
    let core = phone(true);
    let before = SystemClock.now().timestamp_millis();

    core.save_position(book_id(), 2, true).unwrap();

    let heard = core.get_document(book_id(), false, None).unwrap();
    assert_eq!(heard.last_sentence_id, Some(2));
    assert!(heard.listened_at_epoch_ms.is_some_and(|at| (before..=SystemClock.now().timestamp_millis()).contains(&at)));
    assert_eq!(core.document_overview(book_id()).unwrap().summary.listened_at_epoch_ms, heard.listened_at_epoch_ms);

    core.save_position(book_id(), 3, false).unwrap();
    let moved = core.get_document(book_id(), true, None).unwrap();
    assert_eq!((moved.last_sentence_id, moved.listened_at_epoch_ms), (Some(3), None));
}

/// After a start, and after five quiet minutes, no engine is loaded.
#[test]
fn without_an_engine_there_is_no_read_ahead_to_stop() {
    let core = phone(true);

    assert_eq!(core.stop_read_ahead(book_id()).unwrap(), 0);
    assert_eq!(core.stop_all_read_ahead().unwrap(), 0);
    assert_eq!(error_of(core.stop_read_ahead("no book".into())), "DocumentNotFound");
}

fn meta_opened_at(epoch_s: i64) -> DocumentMeta {
    DocumentMeta::added(Timestamp::from_timestamp(epoch_s, 0).unwrap())
}

#[test]
fn a_book_whose_update_failed_is_not_outdated_and_looking_at_it_does_not_open_it() {
    let failed_update = Some(FailedUpdate { cleaner_version: CLEANER_VERSION, tries: u32::MAX });
    let failed = phone_with(|data_dir| save_book_as(data_dir, 1, &DocumentMeta { failed_update, ..meta_opened_at(1_700_000_000) }));
    assert!(!failed.document_overview(book_id()).unwrap().is_outdated);
    assert_eq!(failed.get_document(book_id(), false, None).unwrap().title, "The Quay");
    assert_eq!(failed.document_overview(book_id()).unwrap().summary.last_opened_at_epoch_s, 1_700_000_000);

    let untried = phone_with(|data_dir| save_book_as(data_dir, 1, &meta_opened_at(1_700_000_000)));
    assert!(untried.document_overview(book_id()).unwrap().is_outdated);
}

#[test]
fn damaged_data_is_named_and_the_library_lists_what_it_leaves_out() {
    let folder = |data_dir: &Path| data_dir.join("library").join(book_id());
    let cut = |file: std::path::PathBuf| {
        let bytes = std::fs::read(&file).unwrap();
        std::fs::write(&file, &bytes[..bytes.len() / 2]).unwrap();
    };
    let no_text = phone_with(|data_dir| {
        save_book(data_dir);
        cut(folder(data_dir).join("document.json"));
    });
    assert_eq!(error_of(no_text.get_document(book_id(), true, None)), "DocumentDamaged");
    assert_eq!((no_text.list_recent(10, 0).unwrap().total, no_text.list_damaged().unwrap().len()), (1, 0));

    let no_meta = phone_with(|data_dir| {
        save_book(data_dir);
        std::fs::write(folder(data_dir).join("meta.json"), b"{").unwrap();
    });
    let damaged = no_meta.list_damaged().unwrap();
    assert_eq!(no_meta.list_recent(10, 0).unwrap().total, 0);
    assert_eq!((damaged.len(), damaged[0].title.as_deref(), damaged[0].source_file_name.as_deref()), (1, Some("The Quay"), Some("quay.pdf")));
}

#[test]
fn a_book_gets_a_name_of_its_own_and_its_pdf_s_name_back() {
    let core = phone(true);

    let renamed = core.rename_document(book_id(), Some("  Harbour\nnotes ".into())).unwrap();
    assert_eq!((renamed.title.as_str(), renamed.pdf_title.as_str()), ("Harbour notes", "The Quay"));
    assert_eq!(core.get_document(book_id(), false, None).unwrap().title, "Harbour notes");

    assert_eq!(error_of(core.rename_document(book_id(), Some(" \u{200b} ".into()))), "RequestInvalid");
    assert_eq!(core.rename_document(book_id(), None).unwrap().title, "The Quay");
}

#[test]
fn bookmarks_are_set_noted_and_deleted() {
    let core = phone(true);
    core.set_bookmark(book_id(), 3, None).unwrap();
    let before = SystemClock.now().timestamp();
    let kept = core.set_bookmark(book_id(), 1, Some("  Roof \r\nand  gulls\u{202e}\n".into())).unwrap();
    assert_eq!(kept.note.as_deref(), Some("Roof\nand gulls"), "as the core cleans it");
    assert!(kept.noted_at_epoch_s.is_some_and(|at| at >= before));

    let listed = |core: &Phone| core.list_bookmarks(book_id()).unwrap().into_iter().map(|mark| (mark.sentence_id, mark.note)).collect::<Vec<_>>();
    assert_eq!(listed(&core), [(1, Some("Roof\nand gulls".into())), (3, None)]);

    let marked_again = core.set_bookmark(book_id(), 1, None).unwrap();
    assert_eq!(marked_again.note, kept.note, "marking it once more never takes the note");
    let emptied = core.set_bookmark(book_id(), 1, Some(String::new())).unwrap();
    assert_eq!((emptied.note, emptied.created_at_epoch_s), (None, kept.created_at_epoch_s), "the bookmark stays");

    core.delete_bookmark(book_id(), 1).unwrap();
    core.delete_bookmark(book_id(), 1).unwrap();
    assert_eq!(listed(&core), [(3, None)]);
    assert_eq!(error_of(core.set_bookmark(book_id(), 4, None)), "SentenceNotFound");
}

#[test]
fn a_note_has_as_many_characters_as_the_core_says_and_an_emoji_is_one() {
    let core = phone(true);
    let longest = max_note_chars() as usize;
    let note = |text: String| core.set_bookmark(book_id(), 0, Some(text)).unwrap().note.unwrap();
    assert_eq!(note("🐦".repeat(longest)).chars().count(), longest);
    assert_eq!(note("🐦".repeat(longest + 1)).chars().count(), longest);
}

#[test]
fn a_name_that_an_older_test_build_saved_is_a_note() {
    let core = phone_with(|data_dir| {
        save_book(data_dir);
        let meta = data_dir.join("library").join(book_id()).join("meta.json");
        let mut saved: serde_json::Value = serde_json::from_slice(&std::fs::read(&meta).unwrap()).unwrap();
        saved["bookmarks"] = serde_json::json!([{ "sentenceId": 1, "createdAt": "2026-12-20T10:00:00Z", "name": "Roof" }]);
        std::fs::write(&meta, saved.to_string()).unwrap();
    });
    let bookmark = core.list_bookmarks(book_id()).unwrap().remove(0);
    assert_eq!((bookmark.note.as_deref(), bookmark.noted_at_epoch_s), (Some("Roof"), None));

    let made = core.make_backup(settings(), "0.2.0".into(), None).unwrap();
    let older = String::from_utf8(made.bytes).unwrap().replace("\"note\"", "\"name\"");
    let new = phone(true);
    assert_eq!(new.restore_backup(older.into_bytes(), false, Vec::new()).unwrap().books_updated, 1);
    assert_eq!(new.list_bookmarks(book_id()).unwrap()[0].note.as_deref(), Some("Roof"));
}

#[test]
fn words_in_notes_are_found_once_and_as_soon_as_they_are_written() {
    let core = phone(true);
    let find = |offset| core.search_document(book_id(), "gulls".into(), offset, None).unwrap();
    assert_eq!((find(0).total, find(0).notes.len()), (1, 0));

    core.set_bookmark(book_id(), 3, Some("Ask about\nthe Gulls".into())).unwrap();
    let found = find(0);
    assert_eq!(found.total, 1, "of the text only");
    let note = &found.notes[0];
    assert_eq!((note.sentence_id, note.page_index, format!("{}{}{}", note.before, note.matched, note.after).as_str()), (3, 1, "Ask about the Gulls"));
    assert!(find(1).notes.is_empty(), "with the first page only");
}

#[test]
fn a_changed_note_is_in_the_next_file_for_a_new_phone() {
    let old = phone(true);
    old.save_position(book_id(), 2, true).unwrap();
    old.set_bookmark(book_id(), 1, Some("Roof".into())).unwrap();
    let first = old.make_backup(settings(), "0.2.0".into(), None).unwrap().bytes;
    old.set_bookmark(book_id(), 1, Some("Quay".into())).unwrap();
    let next = old.make_backup(settings(), "0.2.0".into(), Some(first)).unwrap().bytes;

    let new = phone(false);
    assert_eq!(new.restore_backup(next.clone(), true, Vec::new()).unwrap().books_waiting, 1);
    let passed_on = String::from_utf8(new.make_backup(settings(), "0.2.0".into(), None).unwrap().bytes).unwrap();
    for file in [String::from_utf8(next).unwrap(), passed_on] {
        assert!(file.contains("Quay") && !file.contains("Roof"));
    }
}

#[test]
fn words_are_found_whatever_their_accents_also_after_the_memory_was_released() {
    let core = phone(true);
    let find = |offset| core.search_document(book_id(), "CAFE".into(), offset, None).unwrap();

    let found = find(0);
    assert_eq!(found.total, 2);
    assert_eq!(found.items.iter().map(|item| (item.sentence_id, item.matched.as_str())).collect::<Vec<_>>(), [(0, "café"), (2, "cafe")]);

    core.release_memory();
    assert_eq!(find(1).items.len(), 1);

    let given_up = CancelSignal::new();
    given_up.cancel();
    assert_eq!(error_of(core.search_document(book_id(), "gulls".into(), 0, Some(given_up))), "RequestCancelled");
}

fn settings() -> BackupSettingsRecord {
    BackupSettingsRecord {
        voice_id: Some("bf_emma".into()),
        speed_percent: Some(110),
        read_skipped: Some(false),
        read_footnotes: Some(true),
        text_size: Some(22),
        theme: Some("black".into()),
        step_back: Some(false),
        stay_awake: Some(false),
        letter_keys: Some(true),
        page: Some(BackupPageRecord {
            paper: Some("cream".into()),
            letters: Some("clear".into()),
            lines: Some("wide".into()),
            spacing: Some("wider".into()),
            width: Some("narrow".into()),
            quiet: Some(false),
            screen_on: Some(true),
        }),
        pauses: Some(PauseStyleRecord::Natural),
    }
}

#[test]
fn a_backup_brings_place_name_bookmarks_and_settings_to_another_phone_once() {
    let old = phone(true);
    old.save_position(book_id(), 2, true).unwrap();
    old.set_bookmark(book_id(), 1, Some("Roof\nand gulls".into())).unwrap();
    old.rename_document(book_id(), Some("Harbour notes".into())).unwrap();
    let made = old.make_backup(settings(), "0.2.0".into(), None).unwrap();
    assert_eq!((made.books, made.books_left_out, made.waiting_left_out), (1, 0, 0));

    let new = phone(true);
    let summary = new.inspect_backup(made.bytes.clone()).unwrap();
    assert_eq!((summary.device, summary.books_here, summary.books_missing, summary.has_settings), (BackupDeviceRecord::Android, 1, 0, true));

    let restored = new.restore_backup(made.bytes.clone(), true, Vec::new()).unwrap();
    assert_eq!((restored.books_updated, restored.settings), (1, Some(settings())));
    let document = new.get_document(book_id(), false, None).unwrap();
    assert_eq!((document.title.as_str(), document.last_sentence_id), ("Harbour notes", Some(2)));
    assert_eq!(new.list_bookmarks(book_id()).unwrap()[0].note.as_deref(), Some("Roof\nand gulls"));
    assert_eq!(restored.notes_left_out, 0);

    let again = new.restore_backup(made.bytes, false, Vec::new()).unwrap();
    assert_eq!((again.books_updated, again.books_unchanged, again.settings), (0, 1, None));
}

/// More than a file may hold: the longest settings that a restore can bring, and notes in many books. What had no room is told, and the
/// file can be read again.
#[test]
fn a_full_backup_of_this_phone_can_be_read_again() {
    const BOOKS: usize = 110;
    /// So few that a book takes less room than the settings do: no gap at the end of the file hides a wrong sum.
    const NOTES: usize = 25;
    let id = |number: usize| format!("{number:064x}");
    let note = "\u{1f56f}".repeat(max_note_chars() as usize);
    let old = phone_with(|data_dir| {
        for number in 0..BOOKS {
            save_book_of(data_dir, &id(number), &[TEXTS[0]; NOTES], u32::MAX, &DocumentMeta::added(SystemClock.now()));
            let meta = data_dir.join("library").join(id(number)).join("meta.json");
            let mut saved: serde_json::Value = serde_json::from_slice(&std::fs::read(&meta).unwrap()).unwrap();
            let mark = |sentence: usize| serde_json::json!({ "sentenceId": sentence, "createdAt": "2026-12-20T10:00:00Z", "note": note, "notedAt": "2026-12-20T10:00:00Z" });
            saved["bookmarks"] = (0..NOTES).map(mark).collect();
            std::fs::write(&meta, saved.to_string()).unwrap();
        }
    });
    let off: Vec<String> = (0..1_000).map(|number| format!("{number:x>128}")).collect();
    let head = r#""format":"lectrice-backup","version":1,"createdAt":"2026-12-24T10:00:00Z","app":{"kind":"desktop","version":"0.4.0"}"#;
    let of_tomorrow = format!(r#"{{{head},"settings":{{"corrections":{{"off":{}}}}},"books":[]}}"#, serde_json::json!(off));
    old.restore_backup(of_tomorrow.into_bytes(), true, Vec::new()).unwrap();

    let made = old.make_backup(settings(), "0.3.0".into(), None).unwrap();

    let limit = max_backup_bytes() as usize;
    assert_eq!((made.books + made.books_left_out) as usize, BOOKS);
    assert!((limit - 120_000..=limit).contains(&made.bytes.len()), "{}", made.bytes.len());
    for target in [phone(false), old] {
        let summary = target.inspect_backup(made.bytes.clone()).unwrap();
        assert_eq!((summary.books_here + summary.books_missing, summary.books_skipped, summary.has_settings), (made.books, 0, true));
        let report = target.restore_backup(made.bytes.clone(), true, Vec::new()).unwrap();
        assert_eq!((report.books_waiting + report.books_unchanged, report.books_failed, report.settings), (made.books, 0, Some(settings())));
    }
}

#[test]
fn what_a_backup_does_not_say_or_nobody_here_knows_is_missing() {
    let phone = phone(true);
    let restored = |settings: &str| {
        let head = r#""format":"lectrice-backup","version":1,"createdAt":"2026-12-24T10:00:00Z","app":{"kind":"desktop","version":"0.3.0"}"#;
        phone.restore_backup(format!(r#"{{{head},"settings":{settings},"books":[]}}"#).into_bytes(), true, Vec::new()).unwrap().settings.unwrap()
    };
    let of_0_3 = restored(r#"{"theme":"dark"}"#);
    assert_eq!((of_0_3.theme.as_deref(), of_0_3.page, of_0_3.pauses), (Some("dark"), None, None));

    let of_tomorrow = restored(r#"{"pauses":"endless","page":{"paper":"cream","letters":"runes","quiet":"yes"}}"#);
    let page = of_tomorrow.page.unwrap();
    assert_eq!((of_tomorrow.pauses, page.paper.as_deref(), page.letters, page.quiet), (None, Some("cream"), None, None));
}

#[test]
fn every_open_book_keeps_its_place_in_a_restore() {
    let place = |phone: &Phone| phone.document_overview(book_id()).unwrap().summary.last_sentence_id;
    let old = phone(true);
    old.save_position(book_id(), 1, true).unwrap();
    std::thread::sleep(std::time::Duration::from_millis(1_100));
    let newer = phone(true);
    newer.save_position(book_id(), 2, true).unwrap();
    let backup = newer.make_backup(settings(), "0.3.0".into(), None).unwrap().bytes;
    let another = "7a".repeat(32);

    let report = old.restore_backup(backup.clone(), false, vec![another.clone(), book_id()]).unwrap();
    assert_eq!((report.open_book_kept_place, place(&old)), (true, Some(1)));
    let report = old.restore_backup(backup.clone(), false, vec![another]).unwrap();
    assert_eq!((report.open_book_kept_place, place(&old)), (false, Some(2)));
    assert_eq!(error_of(old.restore_backup(backup, false, vec!["no book".into()])), "DocumentNotFound");
}

#[test]
fn the_library_says_how_much_of_a_book_is_left() {
    let core = phone(true);
    let reading = || core.list_recent(10, 0).unwrap().items[0].reading.unwrap();
    let chars = |texts: &[&str]| texts.iter().map(|text| text.chars().count() as u64).sum::<u64>();
    let new = reading();
    assert_eq!((new.is_finished, new.left.text.chars, new.left.text.sentence_breaks), (false, chars(&TEXTS), 3));
    assert_eq!((new.left.cues.chars, new.left.skipped.chars, new.left.footnotes.chars), (0, 0, 0));

    core.save_position(book_id(), 2, true).unwrap();
    assert_eq!((reading().is_finished, reading().left.text.chars), (false, chars(&TEXTS[2..])));
    core.save_position(book_id(), 3, true).unwrap();
    assert!(reading().is_finished);
    assert_eq!(core.document_overview(book_id()).unwrap().summary.reading, Some(reading()));
}

#[test]
fn an_entry_of_the_list_is_switched_off_for_good_and_goes_into_a_backup() {
    let old = phone(true);
    let off = |phone: &Phone| phone.list_corrections().unwrap().into_iter().filter(|entry| !entry.on).map(|entry| entry.id).collect::<Vec<_>>();
    let list = old.list_corrections().unwrap();
    assert!(list.iter().all(|entry| !entry.name.is_empty() && !entry.explanation.is_empty() && !entry.examples.is_empty() && entry.on));
    let has = |kind| list.iter().any(|entry| entry.kind == kind);
    assert!(has(CorrectionKindRecord::Rule) && has(CorrectionKindRecord::Word));

    let switched = old.switch_correction("money".into(), false).unwrap();
    assert_eq!((switched.id.as_str(), switched.on, off(&old)), ("money", false, vec!["money".to_string()]));
    assert_eq!(error_of(old.switch_correction("of-tomorrow".into(), false)), "CorrectionNotFound");

    let backup = old.make_backup(settings(), "0.3.0".into(), None).unwrap().bytes;
    let new = phone(true);
    new.restore_backup(backup.clone(), false, Vec::new()).unwrap();
    assert!(off(&new).is_empty(), "the settings weren't wanted");
    new.restore_backup(backup, true, Vec::new()).unwrap();
    assert_eq!(off(&new), ["money"]);
    assert!(new.switch_correction("money".into(), true).unwrap().on && off(&new).is_empty());
}

#[test]
fn a_restore_says_which_of_two_different_notes_gave_way() {
    let noted = |text: &str| {
        let phone = phone(true);
        phone.set_bookmark(book_id(), 1, Some(text.into())).unwrap();
        phone
    };
    let earlier = noted("Roof");
    std::thread::sleep(std::time::Duration::from_millis(1_100));
    let later = noted("Quay");
    let backup_of = |phone: &Phone| phone.make_backup(settings(), "0.2.0".into(), None).unwrap().bytes;
    let restored = |phone: &Phone, backup| {
        let report = phone.restore_backup(backup, false, Vec::new()).unwrap();
        (report.notes_replaced, report.notes_not_used, phone.list_bookmarks(book_id()).unwrap()[0].note.clone())
    };
    assert_eq!(restored(&later, backup_of(&earlier)), (0, 1, Some("Quay".into())), "the one here is newer");
    assert_eq!(restored(&earlier, backup_of(&later)), (1, 0, Some("Quay".into())));
    assert_eq!(restored(&earlier, backup_of(&later)), (0, 0, Some("Quay".into())), "twice is the same as once");
}

#[test]
fn a_book_that_is_not_here_waits_and_goes_on_into_the_next_backup() {
    let old = phone(true);
    old.save_position(book_id(), 2, true).unwrap();
    let made = old.make_backup(settings(), "0.2.0".into(), None).unwrap();

    let empty = phone(false);
    assert_eq!(empty.restore_backup(made.bytes, false, Vec::new()).unwrap().books_waiting, 1);
    assert_eq!((empty.count_waiting().unwrap(), old.count_waiting().unwrap()), (1, 0));
    let passed_on = empty.make_backup(settings(), "0.2.0".into(), None).unwrap();
    assert_eq!(passed_on.books, 0, "it is not in this library");
    assert_eq!(old.inspect_backup(passed_on.bytes).unwrap().books_here, 1);

    assert_eq!((empty.forget_waiting().unwrap(), empty.count_waiting().unwrap()), (1, 0));
    let after = empty.make_backup(settings(), "0.2.0".into(), None).unwrap();
    assert_eq!(old.inspect_backup(after.bytes).unwrap().books_here, 0, "not passed on any more");
}

#[test]
fn a_book_that_was_only_opened_is_counted_as_one_with_nothing_to_bring_back() {
    let old = phone(true);
    let made = old.make_backup(settings(), "0.2.0".into(), None).unwrap();
    let empty = phone(false);

    let summary = empty.inspect_backup(made.bytes.clone()).unwrap();
    let report = empty.restore_backup(made.bytes, false, Vec::new()).unwrap();

    assert_eq!((summary.books_missing, summary.books_with_nothing), (0, 1));
    assert_eq!((report.books_waiting, report.books_with_nothing), (0, 1));
}

#[test]
fn a_file_that_is_no_backup_or_a_newer_one_is_refused_by_name() {
    let core = phone(true);
    assert_eq!(error_of(core.inspect_backup(b"[[[[".to_vec())), "BackupInvalid");
    assert_eq!(error_of(core.restore_backup(vec![b' '; lectrice_ffi::max_backup_bytes() as usize + 1], true, Vec::new())), "BackupInvalid");
    assert_eq!(error_of(core.inspect_backup(br#"{"format":"lectrice-backup","version":2}"#.to_vec())), "BackupTooNew");
}

#[test]
fn a_page_outside_the_book_and_a_worker_that_does_not_start_are_named_errors() {
    let core = phone(true);
    let page = |index| error_of(core.page_image(book_id(), index, lectrice_ffi::PageImageSize::Fit, None));
    assert_eq!((page(0), page(4)), ("PageNotFound".into(), "PageNotFound".into()));
    assert_eq!(page(1), "PdfReaderMissing");
}
