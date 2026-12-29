//! The core as the app holds it, with an invented book and a voice that says how much it was asked for.

use std::path::{Path, PathBuf};
use std::sync::{Arc, Condvar, Mutex, PoisonError};
use std::time::Duration;

use lectrice_domain::cleaning::CLEANER_VERSION;
use lectrice_domain::document::{Block, BlockKind, Document, DocumentMeta, Sentence};
use lectrice_domain::{
    AppError, AppResult, Audio, Clock, DocumentId, DocumentWriter, ErrorName, HelperEngine, HelperEvent, HelperEvents, HelperItem, HelperState, SentenceId,
    SpeechEngine, SpeechHelper, SpeechRequest, Voice, VoiceGender, VoiceId, VoiceLanguage,
};
use lectrice_infra::{FsDocumentRepository, SystemClock};

use crate::{AudioEncoderSink, ChapterMarkRecord, CoreConfig, CoreResult, LectriceCore, LogLevel, LogSink};

pub(crate) const VOICE: &str = "af_heart";
pub(crate) const ENGINE: &str = "invented-voice";
const SAMPLE_RATE: u32 = 8_000;
/// Of every clip, whatever it says.
pub(crate) const CLIP_MS: u32 = 40;
/// Longer than an export's part of ten minutes.
const LONG_PARAGRAPHS: u32 = 40;

struct NoLog;

impl LogSink for NoLog {
    fn log(&self, _level: LogLevel, _target: String, _message: String, _fields_json: String) {}
}

pub(crate) fn config(folder: &Path) -> CoreConfig {
    CoreConfig {
        data_dir: folder.join("data").display().to_string(),
        cache_dir: folder.join("cache").display().to_string(),
        pdfium_library: "unused".into(),
        default_voice: VOICE.into(),
        read_ahead_minutes: 1,
        keep_minutes_per_document: 60,
        cache_max_mb: 64,
        import_max_mb: 200,
    }
}

struct NoPdfs;

impl crate::PdfWorkerHost for NoPdfs {
    fn start(&self) -> Option<crate::PdfWorkerPipes> {
        None
    }

    fn stop(&self) {}

    fn room_for_cleaning(&self) -> Option<u64> {
        None
    }
}

pub(crate) fn open(folder: &Path) -> Arc<LectriceCore> {
    LectriceCore::new(config(folder), Arc::new(NoLog), Some(Arc::new(NoPdfs))).unwrap()
}

pub(crate) fn id(digits: &str) -> String {
    digits.repeat(32)
}

/// A title, a paragraph, code with its cue, a footnote, and many paragraphs more.
pub(crate) fn save_book(folder: &Path, id: &str, title: &str) {
    let mut numbers = (0..).map(SentenceId);
    let mut sentence = |text: String, page_index| Sentence { id: numbers.next().unwrap(), text, page_index, speech_text: None };
    let block = |id, kind, sentences: Vec<Sentence>| Block {
        id,
        kind,
        level: (kind == BlockKind::Heading).then_some(1),
        page_index: sentences[0].page_index,
        spoken: kind != BlockKind::Code && kind != BlockKind::Footnote,
        text: None,
        sentences,
        cue: None,
        image: None,
    };
    let mut blocks = vec![
        block(0, BlockKind::Heading, vec![sentence("The Harbour in Winter".into(), 1)]),
        block(1, BlockKind::Paragraph, vec![sentence("Dr. Smith counted the boats.".into(), 1), sentence("The ninth one was missing.".into(), 1)]),
    ];
    let cue = sentence("Code example.".into(), 1);
    blocks.push(Block { cue: Some(cue), text: Some("lamp.off()".into()), ..block(2, BlockKind::Code, vec![sentence("lamp.off()".into(), 1)]) });
    blocks.push(block(3, BlockKind::Footnote, vec![sentence("Nobody saw it leave.".into(), 1)]));
    for number in 0..LONG_PARAGRAPHS {
        let text = format!(
            "Boat {number} came in with the evening tide, and the keeper of the lamps wrote its name, its cargo and the hour into the long grey book that lay open by the window of the harbour house"
        );
        let page = 2 + number / 10;
        blocks.push(block(4 + number, BlockKind::Paragraph, vec![sentence(format!("{text}."), page), sentence(format!("{text}, as every night."), page)]));
    }
    let document = Document {
        id: DocumentId::parse(id).unwrap(),
        title: title.into(),
        source_file_name: "harbour.pdf".into(),
        page_count: 5,
        cleaner_version: CLEANER_VERSION,
        pages: Vec::new(),
        toc: Vec::new(),
        blocks,
    };
    FsDocumentRepository::new(&folder.join("data")).save(&document, b"%PDF-invented", &DocumentMeta::added(SystemClock.now())).unwrap();
}

fn clip() -> Audio {
    Audio { samples: vec![0.25; (SAMPLE_RATE * CLIP_MS / 1_000) as usize], sample_rate: SAMPLE_RATE }
}

/// Every clip is as short as the others. It waits before the text it is told to, and can't say the one it is told not to.
#[derive(Default)]
pub(crate) struct InventedVoice {
    said: Mutex<Vec<String>>,
    stops_before: Mutex<Option<String>>,
    fails_at: Mutex<Option<(String, ErrorName)>>,
    goes_on: Condvar,
}

impl InventedVoice {
    pub(crate) fn said(&self) -> Vec<String> {
        self.said.lock().unwrap().clone()
    }

    pub(crate) fn stop_before(&self, text: &str) {
        *self.stops_before.lock().unwrap() = Some(text.into());
    }

    pub(crate) fn fail_at(&self, text: &str, error: ErrorName) {
        *self.fails_at.lock().unwrap() = Some((text.into(), error));
    }

    pub(crate) fn get_well(&self) {
        *self.fails_at.lock().unwrap() = None;
    }

    pub(crate) fn go_on(&self) {
        *self.stops_before.lock().unwrap() = None;
        self.goes_on.notify_all();
    }
}

impl SpeechEngine for InventedVoice {
    fn id(&self) -> &str {
        ENGINE
    }

    fn voices(&self) -> Vec<Voice> {
        vec![Voice { id: VoiceId::new(VOICE), name: "Heart".into(), language: VoiceLanguage::EnUs, gender: VoiceGender::Female }]
    }

    fn sample_rate(&self) -> u32 {
        SAMPLE_RATE
    }

    fn synthesize(&self, request: SpeechRequest) -> AppResult<Audio> {
        let gate = self.stops_before.lock().unwrap_or_else(PoisonError::into_inner);
        drop(self.goes_on.wait_while(gate, |stop| stop.as_deref().is_some_and(|text| request.text.starts_with(text))).unwrap());
        if let Some((_, error)) = self.fails_at.lock().unwrap().as_ref().filter(|(text, _)| request.text.starts_with(text)) {
            return Err(AppError::new(*error));
        }
        self.said.lock().unwrap().push(request.text);
        Ok(clip())
    }
}

/// Speaks at once, but for the text that is too long for it.
pub(crate) struct InventedComputer {
    refuses: &'static str,
    events: Mutex<Option<Arc<dyn HelperEvents>>>,
}

impl InventedComputer {
    pub(crate) fn that_refuses(text: &'static str) -> Arc<Self> {
        Arc::new(Self { refuses: text, events: Mutex::default() })
    }

    /// On a thread of its own, as from the link.
    fn tell(&self, events: Vec<HelperEvent>) {
        if let Some(listener) = self.events.lock().unwrap().clone() {
            std::thread::spawn(move || events.into_iter().for_each(|event| listener.on_event(event)));
        }
    }

    pub(crate) fn go_away(&self) {
        self.tell(vec![HelperEvent::State(HelperState::Lost)]);
    }
}

impl SpeechHelper for InventedComputer {
    fn state(&self) -> HelperState {
        HelperState::Connected
    }

    fn open(&self, _engine: HelperEngine, events: Arc<dyn HelperEvents>) -> AppResult<()> {
        *self.events.lock().unwrap() = Some(events);
        self.tell(vec![HelperEvent::State(HelperState::Connected)]);
        Ok(())
    }

    fn make(&self, items: Vec<HelperItem>) -> AppResult<()> {
        let answer = |item: HelperItem| {
            if item.text.starts_with(self.refuses) {
                HelperEvent::ItemFailed { item_id: item.item_id, error: ErrorName::SpeechSynthesisFailed }
            } else {
                HelperEvent::Clip { item_id: item.item_id, audio: clip() }
            }
        };
        self.tell(items.into_iter().map(answer).collect());
        Ok(())
    }

    fn cancel_all(&self) -> AppResult<()> {
        Ok(())
    }

    fn close(&self) {}
}

/// Its files only say what went in.
#[derive(Default)]
pub(crate) struct InventedEncoder {
    pub(crate) pcm_bytes: Mutex<u64>,
    open: Mutex<PathBuf>,
}

impl AudioEncoderSink for InventedEncoder {
    fn open_part(&self, path: String, _sample_rate: u32) -> CoreResult<u64> {
        *self.open.lock().unwrap() = path.into();
        Ok(1)
    }

    fn write_pcm(&self, _handle: u64, pcm: Vec<u8>) -> CoreResult<()> {
        *self.pcm_bytes.lock().unwrap() += pcm.len() as u64;
        Ok(())
    }

    fn close_part(&self, _handle: u64) -> CoreResult<()> {
        std::fs::write(&*self.open.lock().unwrap(), b"a part").unwrap();
        Ok(())
    }

    fn abandon_part(&self, _handle: u64) {}

    fn assemble(&self, parts: Vec<String>, output_path: String, _title: String, _artist: String, _chapters: Vec<ChapterMarkRecord>) -> CoreResult<()> {
        let bytes: Vec<u8> = parts.iter().flat_map(|part| std::fs::read(part).unwrap()).collect();
        std::fs::write(output_path, bytes).unwrap();
        Ok(())
    }
}

pub(crate) fn wait_until(what: &str, done: impl Fn() -> bool) {
    for _ in 0..1_000 {
        if done() {
            return;
        }
        std::thread::sleep(Duration::from_millis(10));
    }
    panic!("not after ten seconds: {what}");
}
