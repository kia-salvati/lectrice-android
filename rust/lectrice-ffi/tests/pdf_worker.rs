//! The phone's PDF worker path on the laptop: the core asks a host for a worker, and the host runs `run_pdf_worker` over two
//! real pipes in a process of its own, as the service does on the phone (`run_pdf_worker` limits the process it runs in to one
//! job). That process is this test program again, asked for [`worker_process`] only.

use std::io::{PipeReader, PipeWriter};
use std::os::fd::{IntoRawFd, OwnedFd};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::Arc;
use std::time::{Duration, Instant};

use lectrice_ffi::{
    BackupSettingsRecord, CancelSignal, CoreConfig, CoreError, LectriceCore, LogLevel, LogSink, PageImageSize, PdfWorkerHost, PdfWorkerPipes, run_pdf_worker,
};

struct NoLog;

impl LogSink for NoLog {
    fn log(&self, _level: LogLevel, _target: String, _message: String, _fields_json: String) {}
}

const WORKER_PDFIUM: &str = "LECTRICE_TEST_WORKER_PDFIUM";

/// The worker's process: its ends of the pipes are its input and its error output.
#[test]
#[ignore = "started by the tests beside it"]
fn worker_process() {
    let Ok(pdfium) = std::env::var(WORKER_PDFIUM) else { return };
    let problem = run_pdf_worker(0, 2, pdfium);
    std::process::exit(i32::from(problem.is_some()));
}

/// What the host does with the worker's ends of the pipes.
#[derive(Clone, Copy)]
enum Worker {
    Real,
    /// Reads the PDF on a phone that has no memory left to clean its text.
    RealWithoutRoom,
    /// Closes its ends at once, as a worker that dies before it answers.
    Dies,
    /// The service never starts.
    Missing,
    /// Keeps its ends open and never answers.
    Silent,
}

struct ThreadHost {
    worker: Worker,
    pdfium: PathBuf,
}

impl PdfWorkerHost for ThreadHost {
    fn start(&self) -> Option<PdfWorkerPipes> {
        if matches!(self.worker, Worker::Missing) {
            return None;
        }
        let (from_app, to_worker): (PipeReader, PipeWriter) = std::io::pipe().unwrap();
        let (from_worker, to_app): (PipeReader, PipeWriter) = std::io::pipe().unwrap();
        match self.worker {
            Worker::Real | Worker::RealWithoutRoom => {
                let mut worker = Command::new(std::env::current_exe().unwrap());
                worker.args(["--ignored", "--exact", "worker_process", "--nocapture"]).env(WORKER_PDFIUM, &self.pdfium);
                worker.stdin(from_app).stdout(Stdio::null()).stderr(to_app);
                let mut running = worker.spawn().unwrap();
                std::thread::spawn(move || running.wait());
            }
            Worker::Silent => {
                std::thread::spawn(move || {
                    std::thread::sleep(Duration::from_secs(60));
                    drop((from_app, to_app));
                });
            }
            Worker::Dies | Worker::Missing => {}
        }
        Some(PdfWorkerPipes { to_worker_fd: OwnedFd::from(to_worker).into_raw_fd(), from_worker_fd: OwnedFd::from(from_worker).into_raw_fd() })
    }

    fn stop(&self) {}

    fn room_for_cleaning(&self) -> Option<u64> {
        matches!(self.worker, Worker::RealWithoutRoom).then_some(1_000)
    }
}

fn pdfium() -> PathBuf {
    std::env::var_os("LECTRICE_PDFIUM")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../../lectrice/backend/vendor/pdfium/lib/libpdfium.so"))
}

fn config(work: &Path) -> CoreConfig {
    CoreConfig {
        data_dir: work.join("data").display().to_string(),
        cache_dir: work.join("cache").display().to_string(),
        // Never loaded in this process: the worker loads its own.
        pdfium_library: "unused".into(),
        default_voice: "af_heart".into(),
        read_ahead_minutes: 1,
        keep_minutes_per_document: 2,
        cache_max_mb: 64,
        import_max_mb: 200,
    }
}

fn one_page_pdf() -> Vec<u8> {
    let content = "BT /F1 12 Tf 72 720 Td (Folding a paper boat takes one sheet and two minutes of patience.) Tj ET\n";
    let objects = [
        "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
        "<< /Type /Pages /Kids [4 0 R] /Count 1 >>".to_string(),
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".to_string(),
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents 5 0 R >>".to_string(),
        format!("<< /Length {} >>\nstream\n{content}endstream", content.len()),
    ];
    let mut pdf = b"%PDF-1.4\n".to_vec();
    let mut offsets = Vec::new();
    for (index, object) in objects.iter().enumerate() {
        offsets.push(pdf.len());
        pdf.extend_from_slice(format!("{} 0 obj\n{object}\nendobj\n", index + 1).as_bytes());
    }
    let xref_at = pdf.len();
    pdf.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objects.len() + 1).as_bytes());
    for offset in offsets {
        pdf.extend_from_slice(format!("{offset:010} 00000 n \n").as_bytes());
    }
    pdf.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref_at}\n%%EOF\n", objects.len() + 1).as_bytes());
    pdf
}

/// The import's error name, or `None` when it went through.
fn import_with(worker: Worker) -> Option<String> {
    let work = tempfile::tempdir().unwrap();
    let pdf_path = work.path().join("boat.pdf");
    std::fs::write(&pdf_path, one_page_pdf()).unwrap();
    let host = Arc::new(ThreadHost { worker, pdfium: pdfium() });
    let core = LectriceCore::new(config(work.path()), Arc::new(NoLog), Some(host)).unwrap();
    match core.import_pdf(pdf_path.display().to_string(), "boat.pdf".into(), None) {
        Ok(imported) => {
            assert_eq!(imported.summary.page_count, 1);
            None
        }
        Err(CoreError::Failed { name, .. }) => Some(name),
    }
}

#[test]
#[ignore = "needs pdfium from the sibling lectrice checkout (or LECTRICE_PDFIUM)"]
fn a_pdf_is_read_through_the_worker_pipes() {
    assert_eq!(import_with(Worker::Real), None);
}

#[test]
#[ignore = "needs pdfium from the sibling lectrice checkout (or LECTRICE_PDFIUM)"]
fn a_phone_without_memory_for_the_cleaning_says_so() {
    assert_eq!(import_with(Worker::RealWithoutRoom).as_deref(), Some("NotEnoughMemory"));
}

struct Opened {
    core: Arc<LectriceCore>,
    id: String,
    _work: tempfile::TempDir,
}

fn opened_with(worker: Worker) -> Opened {
    let work = tempfile::tempdir().unwrap();
    let pdf_path = work.path().join("boat.pdf");
    std::fs::write(&pdf_path, one_page_pdf()).unwrap();
    let core_with = |worker| LectriceCore::new(config(work.path()), Arc::new(NoLog), Some(Arc::new(ThreadHost { worker, pdfium: pdfium() }))).unwrap();
    let id = core_with(Worker::Real).import_pdf(pdf_path.display().to_string(), "boat.pdf".into(), None).unwrap().summary.id;
    Opened { core: core_with(worker), id, _work: work }
}

#[test]
#[ignore = "needs pdfium from the sibling lectrice checkout (or LECTRICE_PDFIUM)"]
fn a_page_is_drawn_through_the_worker_pipes_in_both_sizes() {
    let Opened { core, id, _work } = opened_with(Worker::Real);
    for (size, longer_side) in [(PageImageSize::Fit, 1440), (PageImageSize::Zoom, 2400)] {
        let page = core.page_image(id.clone(), 1, size, None).unwrap();
        assert_eq!(page.height, longer_side);
        assert!(page.bytes.starts_with(b"\x89PNG") || page.bytes.starts_with(&[0xff, 0xd8]));
    }
}

/// As when the person leaves the page, or goes on to the next one.
#[test]
#[ignore = "needs pdfium from the sibling lectrice checkout (or LECTRICE_PDFIUM)"]
fn a_page_that_nobody_waits_for_ends_at_once() {
    let Opened { core, id, _work } = opened_with(Worker::Silent);
    let signal = CancelSignal::new();
    let page = std::thread::spawn({
        let (core, signal) = (core.clone(), signal.clone());
        move || core.page_image(id, 1, PageImageSize::Fit, Some(signal))
    });
    std::thread::sleep(Duration::from_millis(200));
    assert!(!page.is_finished());
    let started = Instant::now();
    signal.cancel();
    let Err(CoreError::Failed { name, .. }) = page.join().unwrap() else { panic!("the page was drawn") };
    assert_eq!(name, "RequestCancelled");
    assert!(started.elapsed() < Duration::from_secs(2), "{:?}", started.elapsed());
}

#[test]
#[ignore = "needs pdfium from the sibling lectrice checkout (or LECTRICE_PDFIUM)"]
fn a_restored_place_waits_for_its_pdf_also_over_a_restart() {
    let settings = BackupSettingsRecord {
        voice_id: None,
        speed_percent: None,
        read_skipped: None,
        read_footnotes: None,
        text_size: None,
        theme: None,
        step_back: None,
        stay_awake: None,
        letter_keys: None,
        page: None,
        pauses: None,
    };
    let Opened { core, id, _work } = opened_with(Worker::Real);
    core.rename_document(id.clone(), Some("Paper boats".into())).unwrap();
    let backup = core.make_backup(settings, "0.2.0".into(), None).unwrap();

    let other = tempfile::tempdir().unwrap();
    let start = || LectriceCore::new(config(other.path()), Arc::new(NoLog), Some(Arc::new(ThreadHost { worker: Worker::Real, pdfium: pdfium() }))).unwrap();
    assert_eq!(start().restore_backup(backup.bytes, false, Vec::new()).unwrap().books_waiting, 1);
    let pdf_path = other.path().join("renamed.pdf");
    std::fs::write(&pdf_path, one_page_pdf()).unwrap();
    let imported = start().import_pdf(pdf_path.display().to_string(), "renamed.pdf".into(), None).unwrap();
    assert_eq!((imported.summary.id, imported.summary.title.as_str()), (id, "Paper boats"));
}

/// As when the person presses Cancel, and then opens the same PDF again.
#[test]
fn a_cancelled_import_ends_at_once_and_leaves_nothing() {
    let work = tempfile::tempdir().unwrap();
    let pdf_path = work.path().join("boat.pdf");
    std::fs::write(&pdf_path, one_page_pdf()).unwrap();
    let host = Arc::new(ThreadHost { worker: Worker::Silent, pdfium: pdfium() });
    let core = LectriceCore::new(config(work.path()), Arc::new(NoLog), Some(host)).unwrap();
    for _ in 0..2 {
        let signal = CancelSignal::new();
        let import = std::thread::spawn({
            let (core, signal, path) = (core.clone(), signal.clone(), pdf_path.display().to_string());
            move || core.import_pdf(path, "boat.pdf".into(), Some(signal))
        });
        std::thread::sleep(Duration::from_millis(200));
        assert!(!import.is_finished());
        let started = Instant::now();

        signal.cancel();
        signal.cancel();

        let Err(CoreError::Failed { name, .. }) = import.join().unwrap() else { panic!("the import went through") };
        assert_eq!(name, "RequestCancelled");
        assert!(started.elapsed() < Duration::from_secs(2), "{:?}", started.elapsed());
        let library = work.path().join("data").join("library");
        assert!(!library.exists() || std::fs::read_dir(library).unwrap().next().is_none());
    }
    assert!(pdf_path.exists());
}

/// The phone ended the app in the middle of an import: the next start clears its pictures away.
#[test]
fn what_an_ended_app_left_of_an_import_goes_at_the_next_start() {
    let work = tempfile::tempdir().unwrap();
    let left = work.path().join("data").join("library").join("ab".repeat(32));
    std::fs::create_dir_all(left.join("images")).unwrap();
    std::fs::write(left.join("images").join("one.png"), b"picture").unwrap();
    LectriceCore::new(config(work.path()), Arc::new(NoLog), Some(Arc::new(ThreadHost { worker: Worker::Missing, pdfium: pdfium() }))).unwrap();
    assert!(!left.exists());
}

#[test]
fn a_worker_that_dies_or_never_starts_is_a_named_error() {
    assert_eq!(import_with(Worker::Dies).as_deref(), Some("PdfReadFailed"));
    assert_eq!(import_with(Worker::Missing).as_deref(), Some("PdfReaderMissing"));
}
