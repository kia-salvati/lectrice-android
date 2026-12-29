//! The Android composition root: picks the adapters, then wires them with `lectrice_app::services::assemble` (shared
//! with the desktop server).

use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Instant;

use lectrice_app::documents::Openings;
use lectrice_app::exports::ExportSettings;
use lectrice_app::services::{Adapters, ExportServices, Services, Settings, SpeechOptions, assemble_with};
use lectrice_app::speech::ReadAheadSettings;
use lectrice_domain::cleaning::RuleBasedCleaner;
use lectrice_domain::{AppError, AppResult, ErrorName, PdfPageSource, SpeechEngine, SpeechHelper, Voice, VoiceId};
use lectrice_infra::{
    CachedLibrary, DeferredEngineInfo, DeferredSpeechEngine, FsAudioCache, FsCorrectionStore, FsDocumentRepository, FsExportRecordStore, FsVoiceSampleCache,
    FsWaitingPlaces, IsolatedPdfReader, KokoroSettings, KokoroSpeechEngine, PdfLimits, PdfReader, PdfiumTextSource, SentencexSplitter, Sha256ContentHasher,
    SonicTimeStretch, SystemClock, WavDecoder, WavEncoder,
};
use tracing::{info, warn};

use crate::errors::CoreErrorInfo;

/// What a phone keeps in memory while it cleans grows with the characters read, and with the texts they come in: up to 2 kB for each.
/// A dense 1 000-page book has about 3 million characters in 49 000 texts; a file built to hold the desktop's 20 million in a million
/// texts would need more memory than a phone has.
const PHONE_PDF_LIMITS: PdfLimits = PdfLimits { max_chars: 6_000_000, max_texts: 200_000, ..PdfLimits::DEFAULT };
use crate::exporter_slot::ExporterSlot;
use crate::helper::VoiceMemory;
use crate::pdf_worker::{PdfWorkerHost, ServiceWorkerLauncher};
use crate::records::{CoreConfig, EngineConfig, EngineStatus};

const TARGET: &str = "lectrice_ffi";
const BYTES_PER_MB: u64 = 1024 * 1024;
/// Parsed documents kept in memory (a book's `document.json` is a few hundred KB to a few MB).
const DOCUMENT_CACHE_CAPACITY: usize = 2;

pub type Library = CachedLibrary<FsDocumentRepository>;

/// The adapters that outlive an engine reload.
pub struct Storage {
    pub library: Arc<Library>,
    openings: Arc<Openings>,
    audio_cache: Arc<FsAudioCache>,
    pdf_source: Arc<dyn PdfReader>,
    /// The same reader, when it is the worker process: pages are never drawn in the app's own.
    page_source: Option<Arc<dyn PdfPageSource>>,
    voice_samples: Arc<FsVoiceSampleCache>,
    export_records: Arc<FsExportRecordStore>,
    waiting_places: Arc<FsWaitingPlaces>,
    /// "Words from Lectrice". It reads its file only once.
    corrections: Arc<FsCorrectionStore>,
    pub exporter: Arc<ExporterSlot>,
}

impl Storage {
    /// `pdf_worker`: PDFs are read in that service process (main repo `docs/2026-12-21-pdf-process-spec.md`); `None`
    /// reads them in this process.
    pub fn open(config: &CoreConfig, pdf_worker: Option<Arc<dyn PdfWorkerHost>>) -> AppResult<Self> {
        let data_dir = PathBuf::from(&config.data_dir);
        let cache_dir = PathBuf::from(&config.cache_dir);
        let started = Instant::now();
        let audio_cache = FsAudioCache::open(&cache_dir, config.cache_max_mb.saturating_mul(BYTES_PER_MB))?;
        info!(target: TARGET, cache_max_mb = config.cache_max_mb, scan_ms = elapsed_ms(started), "audio cache opened");
        let (pdf_source, page_source) = open_pdf_reader(config, pdf_worker)?;
        Ok(Self {
            library: Arc::new(CachedLibrary::new(Arc::new(FsDocumentRepository::new(&data_dir)), DOCUMENT_CACHE_CAPACITY)),
            openings: Arc::default(),
            audio_cache: Arc::new(audio_cache),
            pdf_source,
            page_source,
            voice_samples: Arc::new(FsVoiceSampleCache::new(&cache_dir)),
            export_records: Arc::new(FsExportRecordStore::new(&data_dir)),
            waiting_places: Arc::new(FsWaitingPlaces::new(&data_dir)),
            corrections: Arc::new(FsCorrectionStore::new(&data_dir)),
            exporter: Arc::new(ExporterSlot::default()),
        })
    }
}

type PdfReaders = (Arc<dyn PdfReader>, Option<Arc<dyn PdfPageSource>>);

fn open_pdf_reader(config: &CoreConfig, pdf_worker: Option<Arc<dyn PdfWorkerHost>>) -> AppResult<PdfReaders> {
    Ok(match pdf_worker {
        Some(host) => {
            info!(target: TARGET, "PDFs are read in the worker process");
            let reader = Arc::new(IsolatedPdfReader::new(Arc::new(ServiceWorkerLauncher(host)), PHONE_PDF_LIMITS));
            (reader.clone(), Some(reader))
        }
        None => (Arc::new(PdfiumTextSource::new(Path::new(&config.pdfium_library))?.with_limits(PHONE_PDF_LIMITS)), None),
    })
}

pub struct LoadedEngine {
    pub engine: Arc<dyn SpeechEngine>,
    pub load_ms: u64,
}

/// `Missing` when the model folder isn't there (not downloaded yet); `Failed` when it is there but doesn't load.
pub fn load_engine(config: &EngineConfig) -> (EngineStatus, Option<LoadedEngine>) {
    let EngineConfig::Kokoro { model_dir, variant, num_threads, provider, engine_id } = config;
    if !Path::new(model_dir).is_dir() {
        info!(target: TARGET, variant = ?variant, "model folder missing, no engine");
        return (EngineStatus::Missing, None);
    }
    let settings = KokoroSettings { model_dir: PathBuf::from(model_dir), variant: (*variant).into(), num_threads: *num_threads, provider: provider.clone() };
    let started = Instant::now();
    match load_kokoro(&settings, engine_id.as_deref()) {
        Ok(engine) => {
            let load_ms = elapsed_ms(started);
            info!(target: TARGET, engine_id = engine.id(), num_threads, provider = provider.as_str(), load_ms, "speech engine loaded");
            let status = EngineStatus::Ready { engine_id: engine.id().to_string(), load_ms };
            (status, Some(LoadedEngine { engine, load_ms }))
        }
        Err(error) => {
            warn!(target: TARGET, variant = ?variant, num_threads, provider = provider.as_str(), error = %error, "speech engine failed to load");
            (EngineStatus::Failed { error: CoreErrorInfo::from(error.primary()) }, None)
        }
    }
}

fn load_kokoro(settings: &KokoroSettings, engine_id: Option<&str>) -> AppResult<Arc<dyn SpeechEngine>> {
    let engine = Arc::new(KokoroSpeechEngine::load(settings)?);
    Ok(match engine_id {
        Some(id) => Arc::new(BundleSpeechEngine::new(engine, id.to_string())),
        None => engine,
    })
}

/// With the computer helper on (file 24): the engine knows its id, voices and sample rate without loading the model,
/// and loads only when this phone has to speak itself (C46) and `memory` has room for it. `Missing` when the model folder isn't there.
pub fn load_engine_deferred(config: &EngineConfig, memory: Option<Arc<dyn VoiceMemory>>) -> (EngineStatus, Option<(LoadedEngine, Arc<DeferredSpeechEngine>)>) {
    let EngineConfig::Kokoro { model_dir, variant, num_threads, provider, engine_id } = config;
    if !Path::new(model_dir).is_dir() {
        info!(target: TARGET, variant = ?variant, "model folder missing, no engine");
        return (EngineStatus::Missing, None);
    }
    let settings = KokoroSettings { model_dir: PathBuf::from(model_dir), variant: (*variant).into(), num_threads: *num_threads, provider: provider.clone() };
    let known = KokoroSpeechEngine::deferred(settings.clone(), engine_id.clone());
    let known = DeferredEngineInfo {
        engine_id: known.id().to_string(),
        revision: known.revision().to_string(),
        sample_rate: known.sample_rate(),
        voices: known.voices(),
    };
    let engine_id = engine_id.clone();
    let deferred = Arc::new(DeferredSpeechEngine::new(known, move || load_if_room(memory.as_deref(), || load_kokoro(&settings, engine_id.as_deref()))));
    info!(target: TARGET, engine_id = deferred.id(), num_threads, "speech engine ready to load on first use");
    let status = EngineStatus::Ready { engine_id: deferred.id().to_string(), load_ms: 0 };
    (status, Some((LoadedEngine { engine: deferred.clone(), load_ms: 0 }, deferred)))
}

fn load_if_room<T>(memory: Option<&dyn VoiceMemory>, load: impl FnOnce() -> AppResult<T>) -> AppResult<T> {
    if memory.is_none_or(VoiceMemory::has_room) {
        return load();
    }
    Err(AppError::new(ErrorName::SpeechEngineUnavailable).with_detail("not enough memory for the phone's own voice"))
}

/// The engine's voices without loading it, so the voice menus work before a model is there.
pub fn voice_catalog() -> Vec<Voice> {
    KokoroSpeechEngine::voice_catalog()
}

/// Stands in for a voice while none is loaded: the core changes exports only beside an engine. It says nothing, and no export is made with it.
struct NoVoice;

impl NoVoice {
    /// Records of the first version have no engine yet: they get the next real one, and not this.
    const ID: &str = "";
    const SAMPLE_RATE: u32 = 24_000;
}

impl SpeechEngine for NoVoice {
    fn id(&self) -> &str {
        Self::ID
    }

    fn voices(&self) -> Vec<Voice> {
        voice_catalog()
    }

    fn sample_rate(&self) -> u32 {
        Self::SAMPLE_RATE
    }

    fn synthesize(&self, _request: lectrice_domain::SpeechRequest) -> AppResult<lectrice_domain::Audio> {
        Err(AppError::new(ErrorName::SpeechEngineUnavailable))
    }
}

/// Changes an export while no voice is loaded, and gives the services that know of it.
pub fn change_exports_without_voice<T>(
    config: &CoreConfig,
    storage: &Storage,
    change: impl FnOnce(&ExportServices) -> AppResult<T>,
) -> AppResult<(T, Services)> {
    let stand_in = LoadedEngine { engine: Arc::new(NoVoice), load_ms: 0 };
    let changed = change(&*assemble_services(config, storage, Some(&stand_in), None)?.exports()?)?;
    Ok((changed, assemble_services(config, storage, None, None)?))
}

/// `helper`: the paired computer, when the helper is on (file 24); the services then fill through it.
pub fn assemble_services(config: &CoreConfig, storage: &Storage, engine: Option<&LoadedEngine>, helper: Option<Arc<dyn SpeechHelper>>) -> AppResult<Services> {
    let adapters = Adapters {
        hasher: Arc::new(Sha256ContentHasher),
        pdf_source: storage.pdf_source.clone(),
        figure_source: storage.pdf_source.clone(),
        page_source: storage.page_source.clone(),
        cleaner: Arc::new(RuleBasedCleaner),
        splitter: Arc::new(SentencexSplitter),
        reader: storage.library.clone(),
        writer: storage.library.clone(),
        openings: storage.openings.clone(),
        clock: Arc::new(SystemClock),
        speech_engine: engine.map(|loaded| loaded.engine.clone()),
        speech_engine_load_ms: engine.and_then(|loaded| u32::try_from(loaded.load_ms).ok()),
        audio_cache: storage.audio_cache.clone(),
        audio_retention: storage.audio_cache.clone(),
        audio_encoder: Arc::new(WavEncoder),
        audio_decoder: Arc::new(WavDecoder),
        voice_samples: storage.voice_samples.clone(),
        exporter: storage.exporter.clone(),
        export_records: storage.export_records.clone(),
        waiting_places: storage.waiting_places.clone(),
        corrections: storage.corrections.clone(),
        time_stretch: Some(Arc::new(SonicTimeStretch)),
    };
    let settings = Settings {
        import_max_bytes: usize::try_from(config.import_max_mb.saturating_mul(BYTES_PER_MB)).unwrap_or(usize::MAX),
        default_voice: VoiceId::new(config.default_voice.trim()),
        read_ahead: ReadAheadSettings { read_ahead_minutes: config.read_ahead_minutes, keep_minutes_per_document: config.keep_minutes_per_document },
        export: ExportSettings::default(),
    };
    assemble_with(adapters, settings, SpeechOptions { helper, ..SpeechOptions::default() })
}

pub fn elapsed_ms(started: Instant) -> u64 {
    u64::try_from(started.elapsed().as_millis()).unwrap_or(u64::MAX)
}

/// The core's Kokoro adapter names an engine after its model file slot, and our Fast and Small bundles share the
/// official int8 slot. Each bundle's engine reports the bundle's own id (as the desktop app does), so clips and exports
/// never mix. Another engine kind plugs in next to it in [`load_engine`].
pub struct BundleSpeechEngine {
    inner: Arc<dyn SpeechEngine>,
    engine_id: String,
}

impl BundleSpeechEngine {
    pub fn new(inner: Arc<dyn SpeechEngine>, engine_id: String) -> Self {
        Self { inner, engine_id }
    }
}

impl SpeechEngine for BundleSpeechEngine {
    fn id(&self) -> &str {
        &self.engine_id
    }

    fn voices(&self) -> Vec<lectrice_domain::Voice> {
        self.inner.voices()
    }

    fn sample_rate(&self) -> u32 {
        self.inner.sample_rate()
    }

    fn synthesize(&self, request: lectrice_domain::SpeechRequest) -> AppResult<lectrice_domain::Audio> {
        self.inner.synthesize(request)
    }

    fn revision(&self) -> &str {
        self.inner.revision()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Room(bool);

    impl VoiceMemory for Room {
        fn has_room(&self) -> bool {
            self.0
        }
    }

    #[test]
    fn a_voice_is_loaded_later_only_with_the_memory_for_it() {
        assert!(load_if_room(Some(&Room(true)), || Ok(())).is_ok());
        let refused = load_if_room(Some(&Room(false)), || -> AppResult<()> { panic!("Android would have ended the app") });
        assert_eq!(refused.unwrap_err().primary(), ErrorName::SpeechEngineUnavailable);
    }
}
