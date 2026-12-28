//! "Words from Lectrice", the list of corrections of what is spoken, that comes with the app. The core keeps what is switched off; it needs no
//! engine.

use lectrice_app::UseCase;
use lectrice_app::corrections::SwitchCorrectionArgs;
use lectrice_domain::{CorrectionEntry, CorrectionExample, CorrectionKind};

use crate::api::LectriceCore;
use crate::errors::CoreResult;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum CorrectionKindRecord {
    /// A pattern; the examples show one or two of its cases.
    Rule,
    /// Exactly the words of its examples.
    Word,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CorrectionExampleRecord {
    pub written: String,
    pub spoken: String,
}

/// `name` and `explanation` are plain words, to be shown as they are.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct CorrectionRecord {
    pub id: String,
    pub kind: CorrectionKindRecord,
    pub name: String,
    pub explanation: String,
    pub examples: Vec<CorrectionExampleRecord>,
    pub on: bool,
}

impl From<CorrectionEntry> for CorrectionRecord {
    fn from(entry: CorrectionEntry) -> Self {
        let CorrectionEntry { id, kind, name, explanation, examples, on } = entry;
        let kind = match kind {
            CorrectionKind::Rule => CorrectionKindRecord::Rule,
            CorrectionKind::Word => CorrectionKindRecord::Word,
        };
        let examples = examples.into_iter().map(|CorrectionExample { written, spoken }| CorrectionExampleRecord { written, spoken }).collect();
        Self { id, kind, name, explanation, examples, on }
    }
}

#[uniffi::export]
impl LectriceCore {
    /// In the order to show. `restore_backup` with settings can have switched some.
    pub fn list_corrections(&self) -> CoreResult<Vec<CorrectionRecord>> {
        Ok(self.services().corrections.list.run(&self.context(), ())?.into_iter().map(CorrectionRecord::from).collect())
    }

    /// Counts for every book from the next sentence that is asked for; clips that Kotlin holds already have the old words. `CorrectionNotFound`
    /// for an id that isn't in the list.
    pub fn switch_correction(&self, id: String, on: bool) -> CoreResult<CorrectionRecord> {
        Ok(self.services().corrections.switch.run(&self.context(), SwitchCorrectionArgs { id, on })?.into())
    }
}
