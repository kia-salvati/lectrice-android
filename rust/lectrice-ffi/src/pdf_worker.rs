//! PDF reading in a service process of its own (main repo `docs/2026-12-21-pdf-process-spec.md` §4). Kotlin starts and
//! ends that process ([`PdfWorkerHost`]); both sides of the job run the core's code over two pipes.

use std::fs::File;
use std::os::fd::{FromRawFd, OwnedFd};
use std::path::Path;
use std::sync::Arc;

use lectrice_domain::{AppError, AppResult, ErrorName};
use lectrice_infra::pdf::worker::{WorkerBudget, WorkerControl, WorkerLauncher, WorkerPipes};
use tracing::warn;

const TARGET: &str = "lectrice_ffi::pdf_worker";

/// The pipe ends the app keeps; Rust owns them once `start` returns them.
#[derive(Debug, Clone, Copy, uniffi::Record)]
pub struct PdfWorkerPipes {
    pub to_worker_fd: i32,
    pub from_worker_fd: i32,
}

/// Kotlin: the worker's service process.
#[uniffi::export(with_foreign)]
pub trait PdfWorkerHost: Send + Sync {
    /// Starts a fresh worker process, hands it its pipe ends, and returns the app's ends (detached, so Rust owns and
    /// closes them). `None` when the process can't be started.
    fn start(&self) -> Option<PdfWorkerPipes>;
    /// Ends the worker process started last, at once. Called more than once per job and from two threads.
    fn stop(&self);
}

/// The phone's [`WorkerLauncher`]: a worker process per job, through Kotlin.
pub struct ServiceWorkerLauncher(pub Arc<dyn PdfWorkerHost>);

impl WorkerLauncher for ServiceWorkerLauncher {
    fn start(&self) -> AppResult<WorkerPipes> {
        let pipes = self.0.start().ok_or_else(|| AppError::new(ErrorName::PdfReaderMissing).with_detail("the PDF worker service did not start"))?;
        Ok(WorkerPipes {
            to_worker: Box::new(owned_file(pipes.to_worker_fd)?),
            from_worker: Box::new(owned_file(pipes.from_worker_fd)?),
            control: Box::new(ServiceControl(self.0.clone())),
        })
    }
}

struct ServiceControl(Arc<dyn PdfWorkerHost>);

impl WorkerControl for ServiceControl {
    fn kill(&self) {
        self.0.stop();
    }

    /// The process is ended after every job: it has answered, and nothing of one PDF should stay for the next.
    fn finish(&self) -> String {
        self.0.stop();
        "stopped".to_string()
    }
}

/// The worker's side, in the service process: one job from `from_app_fd`, the answer to `to_app_fd`. Returns why the
/// memory and time limits couldn't be set (the job ran anyway, in its own process), or why the job failed.
#[uniffi::export]
pub fn run_pdf_worker(from_app_fd: i32, to_app_fd: i32, pdfium_library: String) -> Option<String> {
    let pipes = owned_file(from_app_fd).and_then(|input| Ok((input, owned_file(to_app_fd)?)));
    let (input, output) = match pipes {
        Ok(pipes) => pipes,
        Err(error) => return Some(error.to_string()),
    };
    match lectrice_pdf_worker::serve_confined(Path::new(&pdfium_library), &WorkerBudget::PHONE, input, output) {
        Ok(None) => None,
        Ok(Some(unconfined)) => {
            warn!(target: TARGET, error = %unconfined, "the PDF worker runs without its system limits");
            Some(format!("not confined: {unconfined}"))
        }
        Err(error) => Some(error),
    }
}

/// Takes ownership of a pipe end Kotlin detached for Rust.
fn owned_file(fd: i32) -> AppResult<File> {
    if fd < 0 {
        return Err(AppError::new(ErrorName::PdfReadFailed).with_detail("the PDF worker got no pipe"));
    }
    // SAFETY: Kotlin detaches every fd it passes here (`ParcelFileDescriptor.detachFd`), so it is open and nothing else
    // owns or closes it; from here on only this `OwnedFd` does.
    let fd = unsafe { OwnedFd::from_raw_fd(fd) };
    Ok(File::from(fd))
}
