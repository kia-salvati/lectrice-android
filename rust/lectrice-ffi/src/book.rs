//! What a person does with one book besides listening: its name, bookmarks and their notes, finding words, and a page as the PDF shows it.

use std::sync::Arc;

use lectrice_app::UseCase;
use lectrice_app::documents::{DeleteBookmarkArgs, GetPageImageArgs, PageImageSize as CorePageImageSize, SearchDocumentArgs, SetBookmarkArgs};
use lectrice_app::library::RenameDocumentArgs;
use lectrice_domain::{Bookmark, DocumentId, EncodedImage, MAX_NOTE_CHARS, SearchMatch, SearchPage, SentenceId};

use crate::api::{CancelSignal, LectriceCore};
use crate::errors::CoreResult;
use crate::records::{DocumentSummaryRecord, to_u32};

/// Has no `Debug`: a note must not get into a log.
#[derive(Clone, uniffi::Record)]
pub struct BookmarkRecord {
    pub sentence_id: u32,
    pub created_at_epoch_s: i64,
    pub note: Option<String>,
    /// When the note was last changed; it can be missing beside a note that was a name in a test build.
    pub noted_at_epoch_s: Option<i64>,
}

impl From<Bookmark> for BookmarkRecord {
    fn from(bookmark: Bookmark) -> Self {
        Self {
            sentence_id: bookmark.sentence_id.0,
            created_at_epoch_s: bookmark.created_at.timestamp(),
            note: bookmark.note,
            noted_at_epoch_s: bookmark.noted_at.map(|at| at.timestamp()),
        }
    }
}

/// A place in the shown text, or in a note; `matched` is spelled as it stands there, and `before` and `after` are cut for showing.
#[derive(Clone, uniffi::Record)]
pub struct SearchMatchRecord {
    pub sentence_id: u32,
    pub page_index: u32,
    pub before: String,
    pub matched: String,
    pub after: String,
}

impl From<SearchMatch> for SearchMatchRecord {
    fn from(found: SearchMatch) -> Self {
        Self { sentence_id: found.sentence_id.0, page_index: found.page_index, before: found.before, matched: found.matched, after: found.after }
    }
}

/// Up to 100 matches in the order of the book. A `total` of 10,000 means that many or more.
#[derive(Clone, uniffi::Record)]
pub struct SearchPageRecord {
    /// Of `items` only.
    pub total: u32,
    pub items: Vec<SearchMatchRecord>,
    /// The bookmarks whose note has the words, all of them with the first page and none later.
    pub notes: Vec<SearchMatchRecord>,
}

impl From<SearchPage> for SearchPageRecord {
    fn from(page: SearchPage) -> Self {
        let records = |found: Vec<SearchMatch>| found.into_iter().map(SearchMatchRecord::from).collect();
        Self { total: to_u32(page.total), items: records(page.items), notes: records(page.notes) }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum PageImageSize {
    /// To read: 1,440 pixels on the longer side.
    Fit,
    /// To look closer: 2,400 pixels.
    Zoom,
}

impl From<PageImageSize> for CorePageImageSize {
    fn from(size: PageImageSize) -> Self {
        match size {
            PageImageSize::Fit => Self::Fit,
            PageImageSize::Zoom => Self::Zoom,
        }
    }
}

/// A PNG or JPEG file and its size in pixels.
#[derive(Debug, Clone, uniffi::Record)]
pub struct PageImageRecord {
    pub width: u32,
    pub height: u32,
    pub bytes: Vec<u8>,
}

impl From<EncodedImage> for PageImageRecord {
    fn from(image: EncodedImage) -> Self {
        Self { width: image.width, height: image.height, bytes: image.bytes }
    }
}

/// The longest note, in Unicode code points. What is longer is cut.
#[uniffi::export]
pub fn max_note_chars() -> u32 {
    to_u32(MAX_NOTE_CHARS)
}

#[uniffi::export]
impl LectriceCore {
    /// Gives the book a name of its own, or its PDF's name back (`None`). A name with nothing to see in it is `RequestInvalid`.
    pub fn rename_document(&self, document_id: String, title: Option<String>) -> CoreResult<DocumentSummaryRecord> {
        let args = RenameDocumentArgs { id: DocumentId::parse(&document_id)?, title };
        Ok(self.services().library.rename.run(&self.context(), args)?.into())
    }

    /// In the order of the book.
    pub fn list_bookmarks(&self, document_id: String) -> CoreResult<Vec<BookmarkRecord>> {
        let bookmarks = self.services().documents.list_bookmarks.run(&self.context(), DocumentId::parse(&document_id)?)?;
        Ok(bookmarks.into_iter().map(BookmarkRecord::from).collect())
    }

    /// Marks a sentence, and with a `note` gives its bookmark that one; an empty note takes it away, and `None` leaves the note that is there. What
    /// comes back is what was kept. `TooManyBookmarks` over 500.
    pub fn set_bookmark(&self, document_id: String, sentence_id: u32, note: Option<String>) -> CoreResult<BookmarkRecord> {
        let args = SetBookmarkArgs { id: DocumentId::parse(&document_id)?, sentence_id: SentenceId(sentence_id), note };
        Ok(self.services().documents.set_bookmark.run(&self.context(), args)?.into())
    }

    /// One that isn't there is fine.
    pub fn delete_bookmark(&self, document_id: String, sentence_id: u32) -> CoreResult<()> {
        let args = DeleteBookmarkArgs { id: DocumentId::parse(&document_id)?, sentence_id: SentenceId(sentence_id) };
        Ok(self.services().documents.delete_bookmark.run(&self.context(), args)?)
    }

    /// `offset`: matches to leave out, for the next page of them. Cancelled, the next search goes on with what this one had read.
    pub fn search_document(&self, document_id: String, query: String, offset: u32, cancel: Option<Arc<CancelSignal>>) -> CoreResult<SearchPageRecord> {
        let args = SearchDocumentArgs { id: DocumentId::parse(&document_id)?, query, offset: offset as usize };
        Ok(self.services().documents.search.run(&self.cancellable_context(cancel), args)?.into())
    }

    /// PDF page `page_index` (from 1) as a picture, drawn in the PDF worker's process. Waits while another PDF is read.
    pub fn page_image(&self, document_id: String, page_index: u32, size: PageImageSize, cancel: Option<Arc<CancelSignal>>) -> CoreResult<PageImageRecord> {
        let args = GetPageImageArgs { document_id: DocumentId::parse(&document_id)?, page_index, size: size.into() };
        Ok(self.services().documents.page_image.run(&self.cancellable_context(cancel), args)?.into())
    }

    /// Android asks for memory: drops what can be made again.
    pub fn release_memory(&self) {
        self.services().documents.release_memory();
    }
}
