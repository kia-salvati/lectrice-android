//! What the core says at the end of a book, for all that a book can end in: `ends-of-books.json`, by which the app's own rules are tested
//! (`EndsOfBooksTest.kt`). After a change of the core: `WRITE_ENDS_OF_BOOKS=1 cargo test -p lectrice-ffi --test ends_of_books`, and read the diff.

use std::path::Path;
use std::sync::Arc;

use lectrice_domain::document::{Block, BlockKind, Document, DocumentMeta, Sentence};
use lectrice_domain::{Clock, DocumentId, DocumentWriter, SentenceId};
use lectrice_ffi::{CoreConfig, LectriceCore, LogLevel, LogSink, PdfWorkerHost, PdfWorkerPipes, ReadAloudRecord, ReadingLengthRecord};
use lectrice_infra::{FsDocumentRepository, SystemClock};
use serde_json::{Value, json};

const FILE: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/../../core/model/src/test/resources/ends-of-books.json");
/// So many places at the end of a book are looked at.
const PLACES: u32 = 14;

/// What a book can end in, behind its text; "s" is a sentence, "-" one with nothing to say.
type End = &'static [(BlockKind, &'static str)];

/// [`BlockKind::Note`] stands for a page that is only shown, such as an index.
const ENDS: [End; 16] = {
    use BlockKind::{Caption, Code, Figure, Footnote, ListItem, Note, Paragraph, Table};
    [
        &[],
        &[(Code, "sss")],
        &[(Table, "ss-")],
        &[(Code, "-")],
        &[(Caption, "ss")],
        &[(Footnote, "s"), (Footnote, "ss"), (Footnote, "s")],
        &[(Figure, "")],
        &[(Figure, ""), (Caption, "s"), (Footnote, "ss")],
        &[(Code, "ss"), (Caption, "s"), (Footnote, "ss")],
        &[(Footnote, "ss"), (Table, "ss")],
        &[(Footnote, "s"), (Caption, "s")],
        &[(Code, "s"), (Code, "ss"), (Paragraph, "-")],
        &[(Footnote, "ss"), (ListItem, "s")],
        &[(Caption, "s"), (Paragraph, "s")],
        &[(Note, "sss")],
        &[(Footnote, "ss"), (Note, "ss")],
    ]
};

const READ_ALOUD: [(&str, ReadAloudRecord); 4] = [
    ("text", ReadAloudRecord { skipped_blocks: false, footnotes: false }),
    ("skipped", ReadAloudRecord { skipped_blocks: true, footnotes: false }),
    ("footnotes", ReadAloudRecord { skipped_blocks: false, footnotes: true }),
    ("all", ReadAloudRecord { skipped_blocks: true, footnotes: true }),
];

struct Nothing;

impl LogSink for Nothing {
    fn log(&self, _level: LogLevel, _target: String, _message: String, _fields_json: String) {}
}

impl PdfWorkerHost for Nothing {
    fn start(&self) -> Option<PdfWorkerPipes> {
        None
    }

    fn stop(&self) {}

    fn room_for_cleaning(&self) -> Option<u64> {
        None
    }
}

fn book_id() -> String {
    "e5".repeat(32)
}

/// Two sentences of text, or many before them, and the end. A place in a thick book is only counted roughly.
fn book(paragraphs_before: usize, end: End) -> Document {
    let mut ids = (0u32..).map(SentenceId);
    let mut sentence = |text: &str| Sentence { id: ids.next().unwrap(), text: text.into(), page_index: 1, speech_text: None };
    let before = std::iter::repeat_n((BlockKind::Paragraph, "sssssssss"), paragraphs_before);
    let blocks = before.chain([(BlockKind::Paragraph, "ss")]).chain(end.iter().copied()).zip(0u32..).map(|((kind, sentences), id)| {
        let sentences = sentences.chars().map(|kind| sentence(if kind == 's' { "The quay is quiet." } else { "" })).collect();
        let spoken = kind.is_spoken_by_default() && kind != BlockKind::Note;
        Block { id, kind, level: None, page_index: 1, spoken, text: None, sentences, cue: kind.cue_text().map(&mut sentence), image: None }
    });
    Document {
        id: DocumentId::parse(&book_id()).unwrap(),
        title: "The Quay".into(),
        source_file_name: "quay.pdf".into(),
        page_count: 1,
        cleaner_version: u32::MAX,
        pages: Vec::new(),
        toc: Vec::new(),
        blocks: blocks.collect(),
    }
}

fn core_with(book: &Document, folder: &Path) -> Arc<LectriceCore> {
    let data_dir = folder.join("data");
    FsDocumentRepository::new(&data_dir).save(book, b"%PDF-invented", &DocumentMeta::added(SystemClock.now())).unwrap();
    let config = CoreConfig {
        data_dir: data_dir.display().to_string(),
        cache_dir: folder.join("cache").display().to_string(),
        pdfium_library: "unused".into(),
        default_voice: "af_heart".into(),
        read_ahead_minutes: 1,
        keep_minutes_per_document: 2,
        cache_max_mb: 64,
        import_max_mb: 200,
    };
    LectriceCore::new(config, Arc::new(Nothing), Some(Arc::new(Nothing))).unwrap()
}

/// `[first, last]` of each run of numbers.
fn runs(numbers: &[u32]) -> Vec<[u32; 2]> {
    let mut runs: Vec<[u32; 2]> = Vec::new();
    for &number in numbers {
        match runs.last_mut() {
            Some([_, last]) if *last + 1 == number => *last = number,
            _ => runs.push([number, number]),
        }
    }
    runs
}

fn numbers(length: ReadingLengthRecord) -> [u64; 4] {
    [length.chars, length.sentence_breaks, length.paragraph_breaks, length.title_breaks]
}

fn case(paragraphs_before: usize, end: End) -> Value {
    let folder = tempfile::tempdir().unwrap();
    let document = book(paragraphs_before, end);
    let core = core_with(&document, folder.path());
    let count = document.sentence_count();
    let places: Vec<Value> = (count.saturating_sub(PLACES)..count)
        .map(|place| {
            core.save_position(book_id(), place, false).unwrap();
            let reading = core.document_overview(book_id()).unwrap().summary.reading.unwrap();
            let left = [reading.left.text, reading.left.cues, reading.left.skipped, reading.left.footnotes].map(numbers);
            json!({ "id": place, "isFinished": reading.is_finished, "left": left })
        })
        .collect();
    let orders: Value =
        READ_ALOUD.into_iter().map(|(name, read_aloud)| (name.to_owned(), json!(runs(&core.playback_order(book_id(), read_aloud).unwrap())))).collect();
    let name = end.iter().map(|(kind, sentences)| format!("{kind:?} {sentences}")).collect::<Vec<_>>().join(", ");
    json!({ "end": name, "sentenceCount": count, "orders": orders, "places": places })
}

#[test]
fn the_app_is_tested_with_what_the_core_says_at_the_end_of_a_book() {
    let cases: Vec<String> = [0, 100].into_iter().flat_map(|before| ENDS.map(|end| case(before, end).to_string())).collect();
    let now = format!("{{ \"cases\": [\n{}\n] }}\n", cases.join(",\n"));
    if std::env::var_os("WRITE_ENDS_OF_BOOKS").is_some() {
        std::fs::write(FILE, &now).unwrap();
    }
    let kept: Value = serde_json::from_str(&std::fs::read_to_string(FILE).unwrap()).unwrap();
    let now: Value = serde_json::from_str(&now).unwrap();
    for (kept, now) in kept["cases"].as_array().unwrap().iter().zip(now["cases"].as_array().unwrap()) {
        assert_eq!(kept, now, "{}", now["end"]);
    }
    assert_eq!(kept, now);
}
