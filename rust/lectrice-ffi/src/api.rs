//! The object Kotlin holds. Every call blocks; Kotlin picks the thread.

use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock, RwLockReadGuard, RwLockWriteGuard};
use std::time::{Duration, Instant};

use lectrice_app::documents::{DocumentOverview, GetDocumentArgs, GetFigureImageArgs, ImportPdfArgs, SaveReadingPositionArgs};
use lectrice_app::exports::{EstimateAudioExportArgs, MarkExportSavedArgs, PauseAudioExportArgs, StartAudioExportArgs};
use lectrice_app::library::PurgeRemovedDocumentsArgs;
use lectrice_app::services::{ExportServices, Services, delete_unfinished_at_start, purge_removed_at_start};
use lectrice_app::speech::{PrepareArgs, PrepareStatus, SpeakSentenceArgs, SpokenSentence, VoiceSampleArgs, playback_order};
use lectrice_app::{Cancellation, RequestContext, UseCase};
use lectrice_domain::{
    AppError, AppResult, AudioDecoder, AudiobookInfo, AudiobookMismatch, AudiobookMode, Document, DocumentId, DocumentReader, ErrorName, ExportFormat,
    ExportId, ExportRange, ExportSpeed, ImageId, ListOptions, SentenceId, VoiceId, match_audiobook,
};
use lectrice_infra::export::mp4_map;
use lectrice_infra::{DeferredSpeechEngine, WavDecoder};
use tracing::{info, warn};

use crate::android_exporter::{AndroidExporter, AudioEncoderSink};
use crate::audiobook_records::{AudiobookFileRecord, AudiobookTimelineRecord};
use crate::composition::{
    LoadedEngine, Storage, assemble_services, change_exports_without_voice, elapsed_ms, load_engine, load_engine_deferred, voice_catalog,
};
use crate::errors::{CoreErrorInfo, CoreResult};
use crate::export_records::{AudioExportRecord, ExportEstimateRecord, ExportRequest, PauseReasonRecord, pause_reason};
use crate::helper::{HelperConfig, HelperLink, HelperListener, HelperStateRecord, NetworkBinder, PairOutcome, VoiceMemory, lock};
use crate::log_bridge::{self, LogSink};
use crate::pdf_worker::PdfWorkerHost;
use crate::records::{
    CoreConfig, DamagedBookRecord, DocumentOverviewRecord, DocumentRecord, DocumentSummaryRecord, EngineConfig, EngineStatus, EvictionRecord, ImportResult,
    PauseStyleRecord, PurgeReportRecord, ReadAloudRecord, SpeakArgs, SpeechStatsRecord, SpokenAudio, StorageUsageRecord, SummaryPage, VoiceList,
};

const TARGET: &str = "lectrice_ffi";
const MS_PER_SECOND: u64 = 1000;
/// The player gets its clips without a gap between them, so the core has nothing to take off a pause.
const CLIP_GAP_MS: u32 = 0;

/// What changes when the engine is reloaded: the engine and the services built around it.
pub(crate) struct Loaded {
    pub(crate) services: Services,
    pub(crate) engine: Option<LoadedEngine>,
    status: EngineStatus,
    /// With the computer helper on: the engine loads on first use, and these say which config and link it was built
    /// for (the same pair is not built again, so the session to the computer stays up).
    deferred: Option<Arc<DeferredSpeechEngine>>,
    built_for: Option<(EngineConfig, Arc<HelperLink>)>,
}

impl Loaded {
    fn without_engine(services: Services) -> Self {
        Self { services, engine: None, status: EngineStatus::Missing, deferred: None, built_for: None }
    }
}

/// The computer helper's parts Kotlin hands over (file 24 C49).
#[derive(Default)]
struct HelperSlot {
    binder: Option<Arc<dyn NetworkBinder>>,
    listener: Option<Arc<dyn HelperListener>>,
    memory: Option<Arc<dyn VoiceMemory>>,
    link: Option<Arc<HelperLink>>,
}

/// Kotlin's side of one call it may give up.
#[derive(Default, uniffi::Object)]
pub struct CancelSignal(Cancellation);

#[uniffi::export]
impl CancelSignal {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::default()
    }

    /// The call ends soon after; more than once and after the call has ended is fine.
    pub fn cancel(&self) {
        self.0.cancel();
    }
}

#[derive(uniffi::Object)]
pub struct LectriceCore {
    config: CoreConfig,
    storage: Storage,
    loaded: RwLock<Loaded>,
    /// One engine reload at a time; held for the whole load, while `loaded` is locked only to swap.
    reloading: Mutex<()>,
    helper: Mutex<HelperSlot>,
    next_request: AtomicU64,
}

#[uniffi::export]
impl LectriceCore {
    /// Opens the library and the audio cache, without an engine (it loads with `reload_engine`).
    /// `pdf_worker`: the service process PDFs are read in; `None` reads them in this process.
    #[uniffi::constructor]
    pub fn new(config: CoreConfig, log: Arc<dyn LogSink>, pdf_worker: Option<Arc<dyn PdfWorkerHost>>) -> CoreResult<Arc<Self>> {
        log_bridge::install(log);
        let started = Instant::now();
        let storage = Storage::open(&config, pdf_worker)?;
        let services = assemble_services(&config, &storage, None, None)?;
        purge_removed_at_start(&services)?;
        // One process has one core, so nothing is being imported now.
        delete_unfinished_at_start(&services, Duration::ZERO);
        info!(target: TARGET, open_ms = elapsed_ms(started), "core opened");
        let loaded = Loaded::without_engine(services);
        Ok(Arc::new(Self {
            config,
            storage,
            loaded: RwLock::new(loaded),
            reloading: Mutex::default(),
            helper: Mutex::default(),
            next_request: AtomicU64::new(0),
        }))
    }

    pub fn engine_status(&self) -> EngineStatus {
        self.read().status.clone()
    }

    /// Drops the old engine before loading the new one, so two models are never in memory at once. The model loads
    /// without holding the services lock, so library calls (`list_recent`, `get_document`, `save_position`) don't
    /// wait for it. With the computer helper configured, the engine is deferred (loads on the first sentence this
    /// phone makes itself, or `preload_engine`) and the services fill through the computer.
    pub fn reload_engine(&self, engine: EngineConfig) -> EngineStatus {
        let _reloading = lock(&self.reloading);
        let (link, memory) = {
            let slot = lock(&self.helper);
            (slot.link.clone(), slot.memory.clone())
        };
        {
            let mut loaded = self.write();
            if let (Some(link), Some((built_config, built_link))) = (&link, &loaded.built_for)
                && *built_config == engine
                && Arc::ptr_eq(link, built_link)
            {
                return loaded.status.clone();
            }
            let without_engine = match assemble_services(&self.config, &self.storage, None, None) {
                Ok(services) => services,
                Err(error) => return failed(error),
            };
            *loaded = Loaded::without_engine(without_engine);
        }

        let (status, new_engine, deferred) = match &link {
            Some(_) => match load_engine_deferred(&engine, memory) {
                (status, Some((new_engine, deferred))) => (status, Some(new_engine), Some(deferred)),
                (status, None) => (status, None, None),
            },
            None => {
                let (status, new_engine) = load_engine(&engine);
                (status, new_engine, None)
            }
        };
        let helper = link.as_ref().map(|link| link.port.clone());
        let assembled = new_engine.map(|new_engine| (assemble_services(&self.config, &self.storage, Some(&new_engine), helper), new_engine));
        let mut loaded = self.write();
        loaded.status = match assembled {
            Some((Ok(services), new_engine)) => {
                let built_for = link.map(|link| (engine, link));
                *loaded = Loaded { services, engine: Some(new_engine), status: status.clone(), deferred, built_for };
                status
            }
            Some((Err(error), _)) => failed(error),
            None => status,
        };
        loaded.status.clone()
    }

    /// Cancelled through `cancel`, it fails with `RequestCancelled` and leaves nothing behind.
    pub fn import_pdf(&self, pdf_path: String, file_name: String, cancel: Option<Arc<CancelSignal>>) -> CoreResult<ImportResult> {
        let started = Instant::now();
        let bytes = std::fs::read(&pdf_path).map_err(|error| AppError::new(ErrorName::FileUnreadable).with_source(error))?;
        let services = self.services();
        let imported = services.documents.import_pdf.run(&self.cancellable_context(cancel), ImportPdfArgs { file_name, bytes })?;
        let duration_ms = elapsed_ms(started);
        info!(target: TARGET, doc_id = %imported.summary.id, pages = imported.summary.page_count, sentences = imported.summary.sentence_count, already_in_library = imported.already_in_library, duration_ms, "pdf imported");
        Ok(ImportResult::new(imported, duration_ms))
    }

    /// `mark_opened`: the person opened the book (it moves to the top of the library). Without it (the library's
    /// Continue card, media resumption) the book is only read, unless it must be cleaned again first. `cancel` ends that
    /// cleaning with `RequestCancelled` and leaves the book as it was.
    pub fn get_document(&self, document_id: String, mark_opened: bool, cancel: Option<Arc<CancelSignal>>) -> CoreResult<DocumentRecord> {
        let started = Instant::now();
        let id = DocumentId::parse(&document_id)?;
        let record = match self.peek_document(&id, mark_opened)? {
            Some(record) => record,
            None => {
                let opened = self.services().documents.get_document.run(&self.cancellable_context(cancel), GetDocumentArgs { id })?;
                DocumentRecord::new(opened.document, opened.last_sentence_id, opened.listened_at)
            }
        };
        info!(target: TARGET, doc_id = %document_id, mark_opened, blocks = record.blocks.len(), mapping_ms = elapsed_ms(started), "document handed over");
        Ok(record)
    }

    /// The file of one figure (PNG or JPEG), named by `FigureImageRecord.id`.
    pub fn figure_image(&self, document_id: String, image_id: String) -> CoreResult<Vec<u8>> {
        let args = GetFigureImageArgs { document_id: DocumentId::parse(&document_id)?, image_id: ImageId::parse(&image_id)? };
        Ok(self.services().documents.figure_image.run(&self.context(), args)?)
    }

    /// One book's summary, and whether opening it will clean it again first, without opening it. Counts and keeps how much of it is left, if nobody
    /// has yet.
    pub fn document_overview(&self, document_id: String) -> CoreResult<DocumentOverviewRecord> {
        Ok(self.services().documents.summary.run(&self.context(), DocumentId::parse(&document_id)?)?.into())
    }

    /// The sentence ids the player reads, in order (the same order as the read-ahead).
    pub fn playback_order(&self, document_id: String, read_aloud: ReadAloudRecord) -> CoreResult<Vec<u32>> {
        let id = DocumentId::parse(&document_id)?;
        let document = self.storage.library.find(&id)?.ok_or_else(|| AppError::new(ErrorName::DocumentNotFound))?;
        Ok(playback_order(&document, read_aloud.into()).into_iter().map(|sentence| sentence.0).collect())
    }

    /// The engine's voices; without an engine, the catalog (the same list) so menus work before the model loads.
    pub fn list_voices(&self) -> CoreResult<VoiceList> {
        match self.services().speech() {
            Ok(speech) => Ok(speech.list_voices.run(&self.context(), ())?.into()),
            Err(_) => Ok(VoiceList { voices: voice_catalog().into_iter().map(Into::into).collect(), default_voice_id: self.config.default_voice.clone() }),
        }
    }

    /// Blocks until the clip is ready (from the cache or made now), and moves the read-ahead to this sentence.
    pub fn speak_sentence(&self, args: SpeakArgs) -> CoreResult<SpokenAudio> {
        let SpeakArgs { document_id, sentence_id, voice_id, rate, read_aloud, pauses, plan_ahead } = args;
        let speech = self.services().speech()?;
        let args = SpeakSentenceArgs {
            document_id: DocumentId::parse(&document_id)?,
            sentence_id: SentenceId(sentence_id),
            voice_id: VoiceId::new(voice_id),
            rate,
            read_aloud: read_aloud.into(),
            pauses: pauses.into(),
            clip_gap_ms: CLIP_GAP_MS,
            plan_ahead,
        };
        let spoken = speech.speak_sentence.run(&self.context(), args).map_err(|error| {
            let has_computer = speech.helper.as_ref().is_some_and(|helper| helper.makes_clips());
            if has_computer { only_this_sentence(error) } else { error }
        })?;
        spoken_audio(spoken)
    }

    /// Drops the engine (idle for 5 minutes, or the system asked for memory); `reload_engine` brings it back.
    /// With the helper on, only the model goes: the services and the link to the computer stay.
    pub fn unload_engine(&self) {
        let mut loaded = self.write();
        if loaded.engine.is_none() {
            return;
        }
        if let Some(deferred) = &loaded.deferred {
            deferred.unload();
            return;
        }
        match assemble_services(&self.config, &self.storage, None, None) {
            Ok(services) => {
                *loaded = Loaded { status: EngineStatus::Unloaded, ..Loaded::without_engine(services) };
                info!(target: TARGET, "speech engine unloaded");
            }
            Err(error) => warn!(target: TARGET, error = %error, "engine unload failed, kept loaded"),
        }
    }

    pub fn list_recent(&self, limit: u32, offset: u32) -> CoreResult<SummaryPage> {
        let options = ListOptions { limit: Some(limit as usize), offset: Some(offset as usize) };
        Ok(self.services().documents.list_recent.run(&self.context(), options)?.into())
    }

    /// The books that `list_recent` leaves out because their saved data is damaged. Importing the PDF of one again repairs it.
    pub fn list_damaged(&self) -> CoreResult<Vec<DamagedBookRecord>> {
        Ok(self.services().documents.list_damaged.run(&self.context(), ())?.into_iter().map(DamagedBookRecord::from).collect())
    }

    /// `listened`: the sentence was being read aloud, so the core keeps this moment; `false`: the person moved there.
    pub fn save_position(&self, document_id: String, sentence_id: u32, listened: bool) -> CoreResult<()> {
        let args = SaveReadingPositionArgs { id: DocumentId::parse(&document_id)?, sentence_id: SentenceId(sentence_id), listened };
        Ok(self.services().documents.save_position.run(&self.context(), args)?)
    }

    /// Hides the book at once; `purge_removed` deletes it for good (after the undo window, or at the next start).
    pub fn remove_document(&self, document_id: String) -> CoreResult<()> {
        Ok(self.services().library.remove.run(&self.context(), DocumentId::parse(&document_id)?)?)
    }

    pub fn restore_document(&self, document_id: String) -> CoreResult<DocumentSummaryRecord> {
        Ok(self.services().library.restore.run(&self.context(), DocumentId::parse(&document_id)?)?.into())
    }

    /// `delete_exports_for`: removed books whose finished exports go too.
    pub fn purge_removed(&self, delete_exports_for: Vec<String>) -> CoreResult<PurgeReportRecord> {
        let delete_exports_for = delete_exports_for.iter().map(|id| DocumentId::parse(id)).collect::<Result<Vec<_>, _>>()?;
        Ok(self.services().library.purge_removed.run(&self.context(), PurgeRemovedDocumentsArgs { delete_exports_for })?.into())
    }

    pub fn clear_document_audio(&self, document_id: String) -> CoreResult<EvictionRecord> {
        Ok(self.services().library.clear_document_audio.run(&self.context(), DocumentId::parse(&document_id)?)?.into())
    }

    pub fn storage_usage(&self) -> CoreResult<StorageUsageRecord> {
        Ok(self.services().library.storage_usage.run(&self.context(), ())?.into())
    }

    pub fn clear_audio_cache(&self) -> CoreResult<EvictionRecord> {
        Ok(self.services().library.clear_audio_cache.run(&self.context(), ())?.into())
    }

    /// Stops planning ahead for one book (paused for a minute, sleep timer, book removed). Returns the jobs dropped: none
    /// without an engine, whose plan and queue went with it.
    pub fn stop_read_ahead(&self, document_id: String) -> CoreResult<u32> {
        let id = DocumentId::parse(&document_id)?;
        let Ok(speech) = self.services().speech() else { return Ok(0) };
        Ok(u32::try_from(speech.stop_read_ahead.run(&self.context(), id)?).unwrap_or(u32::MAX))
    }

    pub fn stop_all_read_ahead(&self) -> CoreResult<u32> {
        let Ok(speech) = self.services().speech() else { return Ok(0) };
        Ok(u32::try_from(speech.stop_all_read_ahead.run(&self.context(), ())?).unwrap_or(u32::MAX))
    }

    /// The governor's Full (the setting) or Reduced (2) listening-minutes.
    pub fn set_read_ahead_minutes(&self, minutes: u32) -> CoreResult<()> {
        Ok(self.services().speech()?.set_read_ahead_minutes.run(&self.context(), minutes)?)
    }

    /// Without `pauses` one fixed sentence, to hear the voice; with them a title and three sentences, to hear the pauses. Made on demand and kept
    /// on disk. `cancel` withdraws what isn't made yet and ends it with `RequestCancelled`.
    pub fn speak_voice_sample(&self, voice_id: String, pauses: Option<PauseStyleRecord>, cancel: Option<Arc<CancelSignal>>) -> CoreResult<SpokenAudio> {
        let args = VoiceSampleArgs { voice_id: VoiceId::new(voice_id), pauses: pauses.map(Into::into) };
        spoken_audio(self.services().speech()?.voice_sample.run(&self.cancellable_context(cancel), args)?)
    }

    pub fn speech_stats(&self) -> CoreResult<SpeechStatsRecord> {
        Ok(self.services().speech()?.stats.run(&self.context(), ())?.into())
    }
}

/// Exports (file 10). The runner is a core thread; Kotlin polls `list_all_exports` while a job runs.
#[uniffi::export]
impl LectriceCore {
    /// Hands over Kotlin's AAC encoder; exports are refused until it's set.
    pub fn set_encoder_sink(&self, sink: Arc<dyn AudioEncoderSink>) {
        self.storage.exporter.set(Arc::new(AndroidExporter::new(sink, Path::new(&self.config.data_dir))));
    }

    pub fn start_export(&self, request: ExportRequest) -> CoreResult<AudioExportRecord> {
        let args = StartAudioExportArgs {
            document_id: DocumentId::parse(&request.document_id)?,
            voice_id: VoiceId::new(request.voice_id),
            format: ExportFormat::M4b,
            read_aloud: request.read_aloud.into(),
            pauses: request.pauses.into(),
            speed: ExportSpeed::from_percent(request.speed_percent)?,
            engine_id: request.engine_id,
            range: export_range(request.range_from, request.range_to),
            range_label: request.range_label,
        };
        Ok(self.services().exports()?.start.run(&self.context(), args)?.into())
    }

    pub fn estimate_export(&self, request: ExportRequest) -> CoreResult<ExportEstimateRecord> {
        let args = EstimateAudioExportArgs {
            document_id: DocumentId::parse(&request.document_id)?,
            voice_id: VoiceId::new(request.voice_id),
            engine_id: request.engine_id,
            read_aloud: request.read_aloud.into(),
            pauses: request.pauses.into(),
            speed: ExportSpeed::from_percent(request.speed_percent)?,
            range: export_range(request.range_from, request.range_to),
        };
        Ok(self.services().exports()?.estimate.run(&self.context(), args)?.into())
    }

    /// Every export of every book (the storage screen and the work service); works without an engine.
    pub fn list_all_exports(&self) -> CoreResult<Vec<AudioExportRecord>> {
        Ok(self.services().library.list_all_exports.run(&self.context(), ())?.into_iter().map(Into::into).collect())
    }

    /// Works without an engine, as [`LectriceCore::cancel_export`] does.
    pub fn pause_export(&self, export_id: String, reason: PauseReasonRecord) -> CoreResult<AudioExportRecord> {
        let args = PauseAudioExportArgs { id: ExportId::new(export_id), reason: pause_reason(reason) };
        Ok(self.change_exports(|exports| exports.pause.run(&self.context(), args.clone()))?.into())
    }

    /// Pauses every running export (thermal critical, battery, the time limit).
    pub fn pause_all_exports(&self, reason: PauseReasonRecord) -> CoreResult<Vec<AudioExportRecord>> {
        Ok(self.services().exports()?.pause_all.run(&self.context(), pause_reason(reason))?.into_iter().map(Into::into).collect())
    }

    /// Continues what the system or an engine switch paused, also those that lost their voice.
    pub fn resume_exports(&self) -> CoreResult<Vec<AudioExportRecord>> {
        Ok(self.services().exports()?.resume.run(&self.context(), ())?.into_iter().map(Into::into).collect())
    }

    /// Continues one export, whatever paused it.
    pub fn resume_export(&self, export_id: String) -> CoreResult<AudioExportRecord> {
        Ok(self.services().exports()?.resume_one.run(&self.context(), ExportId::new(export_id))?.into())
    }

    /// Works without an engine: whoever has deleted the voice, or has no memory for it, can still give up what is half made.
    pub fn cancel_export(&self, export_id: String) -> CoreResult<()> {
        self.change_exports(|exports| exports.cancel.run(&self.context(), ExportId::new(export_id.clone())))?;
        Ok(())
    }

    pub fn delete_export(&self, export_id: String) -> CoreResult<()> {
        Ok(self.services().library.delete_export.run(&self.context(), ExportId::new(export_id))?)
    }

    /// The file moved to shared storage (Save to Audiobooks); `uri` is its MediaStore URI.
    pub fn mark_export_saved(&self, export_id: String, uri: String) -> CoreResult<AudioExportRecord> {
        let args = MarkExportSavedArgs { id: ExportId::new(export_id), uri };
        Ok(self.services().library.mark_export_saved.run(&self.context(), args)?.into())
    }
}

/// Prepare (file 14, core C21): make a range of a book ahead into the audio cache.
#[uniffi::export]
impl LectriceCore {
    pub fn start_prepare(
        &self,
        document_id: String,
        voice_id: String,
        read_aloud: ReadAloudRecord,
        from_sentence: u32,
        to_sentence: u32,
    ) -> CoreResult<PrepareStatusRecord> {
        let args = PrepareArgs {
            document_id: DocumentId::parse(&document_id)?,
            voice_id: VoiceId::new(voice_id),
            read_aloud: read_aloud.into(),
            from: SentenceId(from_sentence),
            to: SentenceId(to_sentence),
        };
        Ok(self.services().speech()?.prepare.start(args)?.into())
    }

    /// Stops after the sentence being made; the made clips stay pinned (unplugged, or the engine is needed).
    pub fn stop_prepare(&self, document_id: String) -> CoreResult<()> {
        self.services().speech()?.prepare.stop(&DocumentId::parse(&document_id)?);
        Ok(())
    }

    /// Stops and lifts the pin.
    pub fn cancel_prepare(&self, document_id: String) -> CoreResult<()> {
        Ok(self.services().speech()?.prepare.cancel(&DocumentId::parse(&document_id)?)?)
    }

    pub fn prepare_status(&self, document_id: String) -> CoreResult<PrepareStatusRecord> {
        Ok(self.services().speech()?.prepare.status(&DocumentId::parse(&document_id)?).into())
    }
}

/// The computer helper (file 24 C49). Kotlin owns discovery, the Wi-Fi network, the keys' storage and when the helper
/// runs; the core owns the link, the fill and the rules.
#[uniffi::export]
impl LectriceCore {
    /// The Wi-Fi socket binder, the state listener and the look at the memory, once at start.
    pub fn helper_set_platform(&self, binder: Arc<dyn NetworkBinder>, listener: Arc<dyn HelperListener>, memory: Arc<dyn VoiceMemory>) {
        let mut slot = lock(&self.helper);
        slot.binder = Some(binder);
        slot.listener = Some(listener);
        slot.memory = Some(memory);
    }

    /// Pairs with the computer at `address` ("ip:port") with the code its screen shows. Blocks up to 5 s.
    pub fn helper_pair(&self, address: String, code: String, private_key: Vec<u8>, device_name: String, app_version: String) -> PairOutcome {
        let Some(binder) = lock(&self.helper).binder.clone() else {
            warn!(target: TARGET, "pairing before the platform was set");
            return PairOutcome::Unreachable;
        };
        crate::helper::pair(binder, &address, &code, private_key, device_name, app_version)
    }

    /// Uses this computer from the next `reload_engine` on (`None`: the helper is off or nothing is paired; the
    /// session ends at once). `false` when the config is unusable (a key isn't 32 bytes) or the platform isn't set.
    pub fn helper_configure(&self, config: Option<HelperConfig>) -> bool {
        let mut slot = lock(&self.helper);
        if let Some(old) = slot.link.take() {
            old.port.close();
        }
        let Some(config) = config else {
            info!(target: TARGET, "helper off");
            return true;
        };
        let (Some(binder), Some(listener)) = (slot.binder.clone(), slot.listener.clone()) else { return false };
        match HelperLink::new(config, binder, listener) {
            Some(link) => {
                info!(target: TARGET, peer = &link.peer_id[..8.min(link.peer_id.len())], "helper configured");
                slot.link = Some(Arc::new(link));
                true
            }
            None => false,
        }
    }

    /// Starts helping (the governor is Full or Reduced). `false` without a helper or an engine.
    pub fn helper_start(&self) -> bool {
        let Some(fill) = self.read().services.speech.as_ref().and_then(|speech| speech.helper.clone()) else { return false };
        fill.start().map_err(|error| warn!(target: TARGET, error = %error, "helper start failed")).is_ok()
    }

    /// Stops helping (Off): the computer's queue is dropped and the session ends; the local read-ahead takes over.
    pub fn helper_stop(&self) {
        if let Some(fill) = self.read().services.speech.as_ref().and_then(|speech| speech.helper.clone()) {
            fill.stop();
        }
    }

    /// New "ip:port" candidates for the computer (an NSD sighting); tried at once.
    pub fn helper_set_addresses(&self, addresses: Vec<String>) {
        if let Some(link) = lock(&self.helper).link.clone() {
            link.set_addresses(&addresses);
        }
    }

    /// Skips the reconnect wait (Wi-Fi back, play pressed, the person fixed what needed attention).
    pub fn helper_retry_now(&self) {
        if let Some(link) = lock(&self.helper).link.clone() {
            link.retry_now();
        }
    }

    pub fn helper_status(&self) -> HelperStatusRecord {
        let loaded = self.read();
        let fill = loaded.services.speech.as_ref().and_then(|speech| speech.helper.clone());
        let engine_loaded = match &loaded.deferred {
            Some(deferred) => deferred.is_loaded(),
            None => loaded.engine.is_some(),
        };
        let Some(fill) = fill else {
            return HelperStatusRecord { state: HelperStateRecord::Off, in_flight: 0, sent: 0, stored: 0, failed: 0, engine_loaded };
        };
        let status = fill.status();
        HelperStatusRecord {
            state: HelperStateRecord::from(&status.state),
            in_flight: u32::try_from(status.in_flight).unwrap_or(u32::MAX),
            sent: status.stats.sent,
            stored: status.stats.stored,
            failed: status.stats.failed,
            engine_loaded,
        }
    }

    /// Loads the deferred model now (the link was lost), so the first local sentence doesn't wait. `false` when it
    /// failed or there is no deferred engine.
    pub fn preload_engine(&self) -> bool {
        let Some(deferred) = self.read().deferred.clone() else { return false };
        deferred.preload().map_err(|error| warn!(target: TARGET, error = %error, "engine preload failed")).is_ok()
    }

    /// Stops filling a book through the computer (it switched to its audiobook file, or was removed).
    pub fn helper_stop_document(&self, document_id: String) -> CoreResult<()> {
        let id = DocumentId::parse(&document_id)?;
        if let Some(fill) = self.services().speech.and_then(|speech| speech.helper.clone()) {
            fill.stop_document(&id);
        }
        Ok(())
    }

    /// Prepare through the computer (file 24 §3.13); `HelperUnreachable` when it isn't connected.
    pub fn start_prepare_on_helper(
        &self,
        document_id: String,
        voice_id: String,
        read_aloud: ReadAloudRecord,
        from_sentence: u32,
        to_sentence: u32,
    ) -> CoreResult<PrepareStatusRecord> {
        let args = PrepareArgs {
            document_id: DocumentId::parse(&document_id)?,
            voice_id: VoiceId::new(voice_id),
            read_aloud: read_aloud.into(),
            from: SentenceId(from_sentence),
            to: SentenceId(to_sentence),
        };
        Ok(self.services().speech()?.prepare.start_on_helper(args)?.into())
    }

    /// Whether the book's Prepare range is being made by the computer.
    pub fn prepare_on_helper(&self, document_id: String) -> CoreResult<bool> {
        Ok(self.services().speech()?.prepare.on_helper(&DocumentId::parse(&document_id)?))
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct HelperStatusRecord {
    pub state: HelperStateRecord,
    pub in_flight: u32,
    pub sent: u64,
    pub stored: u64,
    pub failed: u64,
    /// The phone's own model is in memory (it stays unloaded while the computer makes the audio).
    pub engine_loaded: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct PrepareStatusRecord {
    pub ready: u32,
    pub total: u32,
    pub running: bool,
}

impl From<PrepareStatus> for PrepareStatusRecord {
    fn from(status: PrepareStatus) -> Self {
        Self { ready: status.ready, total: status.total, running: status.running }
    }
}

fn export_range(from: Option<u32>, to: Option<u32>) -> Option<ExportRange> {
    Some(ExportRange { from_sentence: SentenceId(from?), to_sentence: SentenceId(to?) })
}

/// Every registry entry, for Kotlin's `ErrorName` mirror test.
#[uniffi::export]
pub fn error_registry() -> Vec<CoreErrorInfo> {
    ErrorName::ALL.iter().map(|name| CoreErrorInfo::from(*name)).collect()
}

/// The shared core's version (its release tag without the `v`).
#[uniffi::export]
pub fn core_version() -> String {
    lectrice_app::CORE_VERSION.to_string()
}

/// While a computer makes the speech, the phone's own voice is asked only for what the computer refuses, a very long sentence for instance. When that
/// voice can't be loaded, nothing is wrong but this sentence: the next one comes from the computer again.
fn only_this_sentence(error: AppError) -> AppError {
    if error.is(ErrorName::SpeechEngineUnavailable) { AppError::new(ErrorName::SpeechSynthesisFailed).with_source(error) } else { error }
}

fn spoken_audio(spoken: SpokenSentence) -> CoreResult<SpokenAudio> {
    let SpokenSentence { bytes: wav, ready_ahead_ms, pause_ms, .. } = spoken;
    let audio = WavDecoder.decode(&wav)?;
    let duration_ms = (audio.samples.len() as u64 * MS_PER_SECOND).checked_div(u64::from(audio.sample_rate)).unwrap_or_default();
    Ok(SpokenAudio { wav, duration_ms: u32::try_from(duration_ms).unwrap_or(u32::MAX), ready_ahead_ms, pause_ms })
}

fn failed(error: AppError) -> EngineStatus {
    warn!(target: TARGET, error = %error, "engine services failed to start");
    EngineStatus::Failed { error: CoreErrorInfo::from(error.primary()) }
}

#[cfg(test)]
impl LectriceCore {
    /// As after [`Self::reload_engine`], with a voice of the test.
    pub(crate) fn use_engine(&self, engine: Arc<dyn lectrice_domain::SpeechEngine>) {
        self.use_engine_and_computer(engine, None);
    }

    pub(crate) fn use_engine_and_computer(&self, engine: Arc<dyn lectrice_domain::SpeechEngine>, computer: Option<Arc<dyn lectrice_domain::SpeechHelper>>) {
        let status = EngineStatus::Ready { engine_id: engine.id().to_string(), load_ms: 0 };
        let engine = LoadedEngine { engine, load_ms: 0 };
        let services = assemble_services(&self.config, &self.storage, Some(&engine), computer).unwrap();
        *self.write() = Loaded { status, engine: Some(engine), ..Loaded::without_engine(services) };
    }
}

impl LectriceCore {
    /// Without an engine the change is made beside a stand-in for one. It waits for an engine that is being loaded, which would not know of it.
    fn change_exports<T>(&self, change: impl Fn(&ExportServices) -> AppResult<T>) -> AppResult<T> {
        if let Ok(exports) = self.services().exports() {
            return change(&exports);
        }
        let _reloading = lock(&self.reloading);
        let mut loaded = self.write();
        if let Ok(exports) = loaded.services.exports() {
            return change(&exports);
        }
        let (changed, services) = change_exports_without_voice(&self.config, &self.storage, change)?;
        loaded.services = services;
        Ok(changed)
    }

    pub(crate) fn read(&self) -> RwLockReadGuard<'_, Loaded> {
        self.loaded.read().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn write(&self) -> RwLockWriteGuard<'_, Loaded> {
        self.loaded.write().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    /// The saved document without marking it opened; `None` when it must be opened through the use case (asked to
    /// mark it, or it is outdated).
    fn peek_document(&self, id: &DocumentId, mark_opened: bool) -> CoreResult<Option<DocumentRecord>> {
        if mark_opened {
            return Ok(None);
        }
        let DocumentOverview { summary, is_outdated } = self.services().documents.summary.run(&self.context(), id.clone())?;
        if is_outdated {
            return Ok(None);
        }
        let document = self.storage.library.find(id)?.ok_or_else(|| AppError::new(ErrorName::DocumentNotFound))?;
        Ok(Some(DocumentRecord::new(document, summary.last_sentence_id, summary.listened_at)))
    }

    /// A clone, so a long call (an import, a synthesis) doesn't hold the lock an engine reload needs.
    pub(crate) fn services(&self) -> Services {
        self.read().services.clone()
    }

    pub(crate) fn context(&self) -> RequestContext {
        self.cancellable_context(None)
    }

    pub(crate) fn cancellable_context(&self, cancel: Option<Arc<CancelSignal>>) -> RequestContext {
        let cancellation = cancel.map(|signal| signal.0.clone()).unwrap_or_default();
        RequestContext::cancellable(format!("ffi-{}", self.next_request.fetch_add(1, Ordering::Relaxed)), cancellation)
    }
}

/// Spec 23: play a book from an audiobook file. Kotlin passes a path it can read (`/proc/self/fd/N` for a content URI).
#[uniffi::export]
impl LectriceCore {
    /// What a file is before it is tied to a book (the import flow: which book its map names, if any).
    pub fn inspect_audiobook(&self, path: String) -> CoreResult<AudiobookFileRecord> {
        let started = Instant::now();
        let info = mp4_map::read_audiobook(Path::new(&path))?;
        info!(target: TARGET, has_map = info.map.is_some(), duration_ms = info.duration_ms, chapters = info.chapters.len(), read_ms = elapsed_ms(started), "audiobook inspected");
        Ok(AudiobookFileRecord::from(&info))
    }

    /// The file's timeline in this book's sentences (or chapters). `AudiobookOtherBook` when its map names another book.
    pub fn match_audiobook(&self, path: String, document_id: String) -> CoreResult<AudiobookTimelineRecord> {
        let started = Instant::now();
        let id = DocumentId::parse(&document_id)?;
        let document = self.storage.library.find(&id)?.ok_or_else(|| AppError::new(ErrorName::DocumentNotFound))?;
        let info = mp4_map::read_audiobook(Path::new(&path))?;
        let timeline = match_audiobook(&document, &info).map_err(|AudiobookMismatch::OtherBook(other)| {
            AppError::new(ErrorName::AudiobookOtherBook).with_detail(format!("the map names document {other}"))
        })?;
        info!(target: TARGET, doc_id = %document_id, mode = ?timeline.mode, remapped = timeline.remapped, matched_percent = timeline.matched_percent, sentences = timeline.sentences.len(), chapters = timeline.chapters.len(), file_speed_percent = timeline.file_speed_percent, match_ms = elapsed_ms(started), "audiobook matched");
        Ok(timeline.into())
    }

    /// The first of `document_ids` whose sentences the file follows, for a file whose map names a book that isn't in the
    /// library (made from another copy of one that is). The file is read once, however many books are tried.
    pub fn follow_audiobook(&self, path: String, document_ids: Vec<String>) -> CoreResult<Option<String>> {
        let started = Instant::now();
        let info = mp4_map::read_audiobook(Path::new(&path))?;
        let mut ids = Vec::with_capacity(document_ids.len());
        for id in &document_ids {
            ids.push(DocumentId::parse(id)?);
        }
        let followed = first_followed(&ids, &info, |id| self.storage.library.find(id))?;
        info!(target: TARGET, tried = ids.len(), followed = followed.is_some(), match_ms = elapsed_ms(started), "audiobook of another copy looked for");
        Ok(followed.map(ToString::to_string))
    }
}

/// The first book whose sentences the file follows; a book is loaded when its turn comes. A file without a map names no
/// book and follows none: its chapter titles alone would fit any book.
fn first_followed<'a>(
    ids: &'a [DocumentId],
    info: &AudiobookInfo,
    load: impl Fn(&DocumentId) -> AppResult<Option<Document>>,
) -> AppResult<Option<&'a DocumentId>> {
    if info.map.is_none() {
        return Ok(None);
    }
    for id in ids {
        let Some(document) = load(id)? else { continue };
        if match_audiobook(&document, info).is_ok_and(|timeline| timeline.mode == AudiobookMode::Sentences) {
            return Ok(Some(id));
        }
    }
    Ok(None)
}

#[cfg(test)]
mod tests {
    use lectrice_domain::audiobook::{LectriceMap, MAP_FORMAT, MAP_VERSION, SentenceMark};
    use lectrice_domain::document::{Block, BlockKind, ReadAloud, Sentence};

    use super::*;

    const TEXTS: [&str; 4] = ["The boat came in.", "Gulls circled the mast.", "The lamp was lit.", "Night fell."];

    fn id(digits: &str) -> DocumentId {
        DocumentId::parse(&digits.repeat(32)).unwrap()
    }

    fn book(id: &DocumentId, texts: &[&str]) -> Document {
        let sentences = (0u32..).zip(texts).map(|(id, text)| Sentence { id: SentenceId(id), text: (*text).into(), page_index: 0, speech_text: None }).collect();
        Document {
            id: id.clone(),
            title: "The Long Book".into(),
            source_file_name: "long.pdf".into(),
            page_count: 1,
            cleaner_version: 4,
            pages: Vec::new(),
            toc: Vec::new(),
            blocks: vec![Block { id: 0, kind: BlockKind::Paragraph, level: None, page_index: 0, spoken: true, text: None, sentences, cue: None, image: None }],
        }
    }

    /// A file made from `copy`, a book that isn't in the library.
    fn file_of(copy: &Document) -> AudiobookInfo {
        let sentences = (0u64..).zip(&copy.blocks[0].sentences).map(|(index, sentence)| SentenceMark::new(sentence, index * 1000)).collect();
        let map = LectriceMap {
            format: MAP_FORMAT.into(),
            version: MAP_VERSION,
            document_id: copy.id.clone(),
            cleaner_version: copy.cleaner_version,
            engine_id: "kokoro-test".into(),
            voice_id: "af_heart".into(),
            speed_percent: 100,
            read_aloud: ReadAloud::default(),
            range: None,
            sample_rate: 24_000,
            duration_ms: 4_500,
            sentences,
        };
        AudiobookInfo { map: Some(map), duration_ms: 4_500, ..Default::default() }
    }

    #[test]
    fn a_file_of_another_copy_follows_the_first_book_with_its_sentences_and_later_books_are_not_loaded() {
        let (other, same, later) = (id("1a"), id("2b"), id("3c"));
        let ids = [other.clone(), id("4d"), same.clone(), later.clone()];
        let info = file_of(&book(&id("ab"), &TEXTS));
        let load = |id: &DocumentId| {
            assert_ne!(id, &later, "a book after the one found is not loaded");
            Ok(match id {
                id if id == &other => Some(book(id, &["Another book.", "With other words.", "And a third line."])),
                id if id == &same => Some(book(id, &TEXTS)),
                _ => None,
            })
        };
        assert_eq!(first_followed(&ids, &info, load).unwrap(), Some(&same));
    }

    #[test]
    fn a_file_without_a_map_follows_no_book() {
        let only = id("2b");
        let info = AudiobookInfo { map: None, ..file_of(&book(&id("ab"), &TEXTS)) };
        let followed = first_followed(std::slice::from_ref(&only), &info, |id| Ok(Some(book(id, &TEXTS)))).unwrap();
        assert_eq!(followed, None, "chapter titles alone tie a file to no book");
    }
}
