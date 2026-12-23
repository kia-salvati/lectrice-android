//! PDF reading in a service process of its own (main repo `docs/2026-12-21-pdf-process-spec.md` §4). Kotlin starts and
//! ends that process ([`PdfWorkerHost`]); both sides of the job run the core's code over two pipes.

use std::fs::File;
use std::io::{self, Read, Write};
use std::os::fd::{FromRawFd, OwnedFd};
use std::path::Path;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};

use lectrice_domain::{AppError, AppResult, ErrorName};
use lectrice_infra::pdf::worker::{WorkerBudget, WorkerControl, WorkerLauncher, WorkerPipes};
use rustix::event::{PollFd, PollFlags, Timespec, poll};
use rustix::io::{Errno, ioctl_fionbio};
use tracing::warn;

const TARGET: &str = "lectrice_ffi::pdf_worker";
/// How often a pipe that has nothing to do looks whether its worker was stopped.
const STOP_CHECK: Timespec = Timespec { tv_sec: 0, tv_nsec: 50_000_000 };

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
    /// The bytes the app may still take now to clean the text a worker read; `None` when the phone can't tell.
    fn room_for_cleaning(&self) -> Option<u64>;
}

/// The phone's [`WorkerLauncher`]: a worker process per job, through Kotlin.
pub struct ServiceWorkerLauncher(pub Arc<dyn PdfWorkerHost>);

impl WorkerLauncher for ServiceWorkerLauncher {
    fn start(&self) -> AppResult<WorkerPipes> {
        let pipes = self.0.start().ok_or_else(|| AppError::new(ErrorName::PdfReaderMissing).with_detail("the PDF worker service did not start"))?;
        let stopped = Arc::new(AtomicBool::new(false));
        let own = |fd| -> AppResult<StoppablePipe> { Ok(StoppablePipe { pipe: owned_file(fd)?, stopped: stopped.clone() }) };
        // Both are taken before either is looked at, so neither stays open when the other is no pipe.
        let (to_worker, from_worker) = (own(pipes.to_worker_fd), own(pipes.from_worker_fd));
        let (to_worker, from_worker) = (to_worker?, from_worker?);
        // Writing gives way too: a worker that takes nothing in leaves its pipe full.
        ioctl_fionbio(&to_worker.pipe, true).map_err(|error| AppError::new(ErrorName::PdfReadFailed).with_source(io::Error::from(error)))?;
        Ok(WorkerPipes {
            to_worker: Box::new(to_worker),
            from_worker: Box::new(from_worker),
            control: Box::new(ServiceControl { host: self.0.clone(), stopped }),
            // The phone's system makes room by ending other apps, so every worker gets its whole budget.
            is_short_of_memory: false,
        })
    }

    fn room_for_cleaning(&self) -> Option<u64> {
        self.0.room_for_cleaning()
    }
}

struct ServiceControl {
    host: Arc<dyn PdfWorkerHost>,
    stopped: Arc<AtomicBool>,
}

impl WorkerControl for ServiceControl {
    /// Also ends the app's side of the pipes: Kotlin can only ask the system to end a process, and the import must not wait
    /// for one that stays.
    fn kill(&self) {
        self.stopped.store(true, Ordering::SeqCst);
        self.host.stop();
    }

    /// The process is ended after every job: it has answered, and nothing of one PDF should stay for the next.
    fn finish(&self) -> String {
        self.kill();
        "stopped".to_string()
    }
}

/// The app's end of a pipe to or from the worker, which gives up once the worker was stopped.
struct StoppablePipe {
    pipe: File,
    stopped: Arc<AtomicBool>,
}

impl StoppablePipe {
    fn wait_for(&self, ready: PollFlags) -> io::Result<()> {
        loop {
            if self.stopped.load(Ordering::SeqCst) {
                return Err(io::Error::other("the PDF worker was stopped"));
            }
            match poll(&mut [PollFd::new(&self.pipe, ready)], Some(&STOP_CHECK)) {
                Ok(0) | Err(Errno::INTR) => {}
                Ok(_) => return Ok(()),
                Err(error) => return Err(error.into()),
            }
        }
    }
}

impl Read for StoppablePipe {
    fn read(&mut self, buffer: &mut [u8]) -> io::Result<usize> {
        self.wait_for(PollFlags::IN)?;
        self.pipe.read(buffer)
    }
}

impl Write for StoppablePipe {
    fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
        self.wait_for(PollFlags::OUT)?;
        self.pipe.write(bytes)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.pipe.flush()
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

#[cfg(test)]
mod tests {
    use std::io::{PipeReader, PipeWriter};
    use std::os::fd::IntoRawFd;
    use std::sync::Mutex;
    use std::time::{Duration, Instant};

    use lectrice_domain::{Cancellation, PdfTextSource};
    use lectrice_infra::{IsolatedPdfReader, PdfLimits};

    use super::*;

    /// A worker process the system can't end: `stop` does nothing, and its ends of the pipes stay open.
    #[derive(Default)]
    struct Unstoppable {
        workers_ends: Mutex<Vec<(PipeReader, PipeWriter)>>,
    }

    impl PdfWorkerHost for Unstoppable {
        fn start(&self) -> Option<PdfWorkerPipes> {
            let (from_app, to_worker) = io::pipe().unwrap();
            let (from_worker, to_app) = io::pipe().unwrap();
            self.workers_ends.lock().unwrap().push((from_app, to_app));
            Some(PdfWorkerPipes { to_worker_fd: OwnedFd::from(to_worker).into_raw_fd(), from_worker_fd: OwnedFd::from(from_worker).into_raw_fd() })
        }

        fn stop(&self) {}

        fn room_for_cleaning(&self) -> Option<u64> {
            None
        }
    }

    #[test]
    fn an_import_ends_at_its_limit_though_the_worker_stays() {
        let limits = PdfLimits { max_duration: Duration::from_millis(300), ..PdfLimits::DEFAULT };
        let reader = IsolatedPdfReader::new(Arc::new(ServiceWorkerLauncher(Arc::new(Unstoppable::default()))), limits);
        let more_than_a_pipe_holds = vec![0; 1024 * 1024];
        for pdf in [&b"short"[..], &more_than_a_pipe_holds] {
            let started = Instant::now();
            assert_eq!(reader.read_runs(pdf, &Cancellation::default()).unwrap_err().primary(), ErrorName::PdfReadFailed);
            assert!(started.elapsed() < Duration::from_secs(5), "{} bytes: {:?}", pdf.len(), started.elapsed());
        }
    }
}
