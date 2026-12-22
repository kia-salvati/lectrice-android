//! The phone's PDF worker path on the laptop: the core asks a host for a worker, and the host runs `run_pdf_worker` on
//! a thread over two real pipes, as the service process does on the phone (its own file: `run_pdf_worker` sets memory
//! and time limits on the process it runs in).

use std::io::{PipeReader, PipeWriter};
use std::os::fd::{IntoRawFd, OwnedFd};
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, Instant};

use lectrice_ffi::{CancelSignal, CoreConfig, CoreError, LectriceCore, LogLevel, LogSink, PdfWorkerHost, PdfWorkerPipes, run_pdf_worker};

struct NoLog;

impl LogSink for NoLog {
    fn log(&self, _level: LogLevel, _target: String, _message: String, _fields_json: String) {}
}

/// What the host does with the worker's ends of the pipes.
#[derive(Clone, Copy)]
enum Worker {
    Real,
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
        let (worker, pdfium) = (self.worker, self.pdfium.display().to_string());
        std::thread::spawn(move || {
            if matches!(worker, Worker::Silent) {
                std::thread::sleep(std::time::Duration::from_secs(60));
            }
            if matches!(worker, Worker::Real) {
                let (input, output) = (OwnedFd::from(from_app).into_raw_fd(), OwnedFd::from(to_app).into_raw_fd());
                assert_eq!(run_pdf_worker(input, output, pdfium), None);
            }
        });
        Some(PdfWorkerPipes { to_worker_fd: OwnedFd::from(to_worker).into_raw_fd(), from_worker_fd: OwnedFd::from(from_worker).into_raw_fd() })
    }

    fn stop(&self) {}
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
