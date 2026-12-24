//! A backup of places, bookmarks with their notes, book names and settings. Kotlin reads and writes the file and owns the settings; the file can come from
//! anywhere, and only the core believes or refuses what is in it.

use lectrice_app::UseCase;
use lectrice_app::backup::{BackupSummary, MAX_BACKUP_BYTES, MadeBackup, MakeBackupArgs, RestoreBackupArgs, RestoreReport};
use lectrice_domain::{BackupApp, BackupDevice, BackupSettings, DocumentId};

use crate::api::LectriceCore;
use crate::errors::CoreResult;
use crate::records::to_u32;

/// What the backup doesn't say, or the device doesn't have, is `None`.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct BackupSettingsRecord {
    pub voice_id: Option<String>,
    pub speed_percent: Option<u32>,
    pub read_skipped: Option<bool>,
    pub read_footnotes: Option<bool>,
    pub text_size: Option<u32>,
    /// "system", "light", "dark" or "black".
    pub theme: Option<String>,
    pub step_back: Option<bool>,
    /// The computer's own, like the next one. Kotlin has no use for them and hands them on.
    pub stay_awake: Option<bool>,
    pub letter_keys: Option<bool>,
}

impl From<BackupSettingsRecord> for BackupSettings {
    fn from(record: BackupSettingsRecord) -> Self {
        let BackupSettingsRecord { voice_id, speed_percent, read_skipped, read_footnotes, text_size, theme, step_back, stay_awake, letter_keys } = record;
        Self { voice_id, speed_percent, read_skipped, read_footnotes, text_size, theme, step_back, stay_awake, letter_keys }
    }
}

impl From<BackupSettings> for BackupSettingsRecord {
    fn from(settings: BackupSettings) -> Self {
        let BackupSettings { voice_id, speed_percent, read_skipped, read_footnotes, text_size, theme, step_back, stay_awake, letter_keys } = settings;
        Self { voice_id, speed_percent, read_skipped, read_footnotes, text_size, theme, step_back, stay_awake, letter_keys }
    }
}

/// The whole file, how many of the books here are in it, and how many had no room or couldn't be read: books that are here, and those that
/// wait for their PDF.
#[derive(Clone, uniffi::Record)]
pub struct MadeBackupRecord {
    pub bytes: Vec<u8>,
    pub books: u32,
    pub books_left_out: u32,
    pub waiting_left_out: u32,
}

impl From<MadeBackup> for MadeBackupRecord {
    fn from(made: MadeBackup) -> Self {
        Self { bytes: made.bytes, books: to_u32(made.books), books_left_out: to_u32(made.books_left_out), waiting_left_out: to_u32(made.waiting_left_out) }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum BackupDeviceRecord {
    Desktop,
    Android,
    Other,
}

impl From<BackupDevice> for BackupDeviceRecord {
    fn from(device: BackupDevice) -> Self {
        match device {
            BackupDevice::Desktop => Self::Desktop,
            BackupDevice::Android => Self::Android,
            BackupDevice::Other => Self::Other,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct BackupSummaryRecord {
    pub created_at_epoch_s: i64,
    pub device: BackupDeviceRecord,
    pub books_here: u32,
    /// They would wait for their PDF.
    pub books_missing: u32,
    /// They aren't here, and the backup has nothing for them.
    pub books_with_nothing: u32,
    pub books_skipped: u32,
    pub has_settings: bool,
}

impl From<BackupSummary> for BackupSummaryRecord {
    fn from(summary: BackupSummary) -> Self {
        Self {
            created_at_epoch_s: summary.created_at.timestamp(),
            device: summary.device.into(),
            books_here: to_u32(summary.books_here),
            books_missing: to_u32(summary.books_missing),
            books_with_nothing: to_u32(summary.books_with_nothing),
            books_skipped: to_u32(summary.books_skipped),
            has_settings: summary.has_settings,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct RestoreReportRecord {
    pub books_updated: u32,
    pub books_unchanged: u32,
    /// They get their place, bookmarks and name when their PDF is added.
    pub books_waiting: u32,
    /// There was no room for them to wait.
    pub books_left_out: u32,
    /// They aren't here, and the backup has nothing for them.
    pub books_with_nothing: u32,
    pub books_skipped: u32,
    pub books_failed: u32,
    pub bookmarks_left_out: u32,
    /// Notes of books that wait, for which there was no room. Their bookmarks are kept.
    pub notes_left_out: u32,
    /// Notes that were here and gave way to a different one of the backup, changed later, at the same bookmark.
    pub notes_replaced: u32,
    /// Notes of the backup that gave way to a different one here.
    pub notes_not_used: u32,
    pub open_book_kept_place: bool,
    /// For Kotlin to use; `None` when they weren't asked for.
    pub settings: Option<BackupSettingsRecord>,
}

impl From<RestoreReport> for RestoreReportRecord {
    fn from(report: RestoreReport) -> Self {
        Self {
            books_updated: to_u32(report.books_updated),
            books_unchanged: to_u32(report.books_unchanged),
            books_waiting: to_u32(report.books_waiting),
            books_left_out: to_u32(report.books_left_out),
            books_with_nothing: to_u32(report.books_with_nothing),
            books_skipped: to_u32(report.books_skipped),
            books_failed: to_u32(report.books_failed),
            bookmarks_left_out: to_u32(report.bookmarks_left_out),
            notes_left_out: to_u32(report.notes_left_out),
            notes_replaced: to_u32(report.notes_replaced),
            notes_not_used: to_u32(report.notes_not_used),
            open_book_kept_place: report.open_book_kept_place,
            settings: report.settings.map(BackupSettingsRecord::from),
        }
    }
}

/// The largest backup that is read. Kotlin stops reading a file there.
#[uniffi::export]
pub fn max_backup_bytes() -> u32 {
    to_u32(MAX_BACKUP_BYTES)
}

#[uniffi::export]
impl LectriceCore {
    /// `previous`: a backup this phone made before; then only books with a new place are read.
    pub fn make_backup(&self, settings: BackupSettingsRecord, app_version: String, previous: Option<Vec<u8>>) -> CoreResult<MadeBackupRecord> {
        let app = BackupApp { kind: BackupDevice::Android, version: app_version };
        Ok(self.services().library.make_backup.run(&self.context(), MakeBackupArgs { app, settings: settings.into(), previous })?.into())
    }

    /// Changes nothing. `BackupInvalid` and `BackupTooNew` say why a file can't be used.
    pub fn inspect_backup(&self, bytes: Vec<u8>) -> CoreResult<BackupSummaryRecord> {
        Ok(self.services().library.inspect_backup.run(&self.context(), bytes)?.into())
    }

    /// Joins the backup with the library; of two different notes at one bookmark the older one goes, and nothing else. Twice is the same as once. `open_book`: its place stays under the listener.
    pub fn restore_backup(&self, bytes: Vec<u8>, with_settings: bool, open_book: Option<String>) -> CoreResult<RestoreReportRecord> {
        let open_book = open_book.map(|id| DocumentId::parse(&id)).transpose()?;
        Ok(self.services().library.restore_backup.run(&self.context(), RestoreBackupArgs { bytes, with_settings, open_book })?.into())
    }

    /// How many books of restored backups wait for their PDF.
    pub fn count_waiting(&self) -> CoreResult<u32> {
        let books = self.services().library.count_waiting.run(&self.context(), ())?;
        Ok(to_u32(books))
    }

    /// Deletes their places, bookmarks and names for good, and says how many books that were.
    pub fn forget_waiting(&self) -> CoreResult<u32> {
        let books = self.services().library.forget_waiting.run(&self.context(), ())?;
        Ok(to_u32(books))
    }
}
