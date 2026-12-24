package app.lectrice.core.data

import app.lectrice.core.model.BackupDevice
import app.lectrice.core.model.BackupSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.lectrice_ffi.BackupDeviceRecord
import uniffi.lectrice_ffi.BackupSummaryRecord
import uniffi.lectrice_ffi.BookmarkRecord
import uniffi.lectrice_ffi.DocumentSummaryRecord
import uniffi.lectrice_ffi.RestoreReportRecord
import uniffi.lectrice_ffi.SearchMatchRecord
import uniffi.lectrice_ffi.SearchPageRecord

class BookMappersTest {
    @Test
    fun `a renamed book keeps its PDF's name, and the time it was heard`() {
        val record = DocumentSummaryRecord("d", "Harbour notes", "The Quay", "quay.pdf", 3u, 40u, 1, 2, lastSentenceId = 7u, listenedAtEpochMs = 1_700_000_000_123)
        val summary = Mappers.summary(record)
        assertEquals(listOf("Harbour notes", "The Quay", 7, 1_700_000_000_123), summary.run { listOf(title, pdfTitle, lastSentenceId, listenedAtMs) })
        assertNull(Mappers.summary(record.copy(listenedAtEpochMs = null)).listenedAtMs)
    }

    @Test
    fun `ten thousand matches are only counted that far`() {
        val match = SearchMatchRecord(3u, 2u, "over the ", "quay", " at night")
        val page = Mappers.searchPage(SearchPageRecord(10_000u, listOf(match), notes = listOf(match.copy(sentenceId = 5u))))
        assertTrue(page.isCountCut)
        assertEquals("over the quay at night", page.items.single().run { before + matched + after })
        assertEquals(listOf(5), page.notes.map { it.sentenceId })
        assertEquals(false, Mappers.searchPage(SearchPageRecord(9_999u, emptyList(), emptyList())).isCountCut)
    }

    @Test
    fun `a backup's settings come back as they went, also the ones that are missing`() {
        val settings = BackupSettings(voiceId = "bf_emma", speedPercent = 110, readFootnotes = true, theme = "black", stayAwake = false, letterKeys = true)
        val report = RestoreReportRecord(1u, 2u, 3u, 4u, 5u, 6u, 7u, 8u, 9u, 10u, 11u, openBookKeptPlace = true, settings = Mappers.record(settings))
        val restored = Mappers.restoreReport(report)
        assertEquals(settings, restored.settings)
        assertEquals((1..11).toList(), restored.run { listOf(booksUpdated, booksUnchanged, booksWaiting, booksLeftOut, booksWithNothing, booksSkipped, booksFailed, bookmarksLeftOut, notesLeftOut, notesReplaced, notesNotUsed) })
        assertNull(Mappers.restoreReport(report.copy(settings = null)).settings)
    }

    @Test
    fun `a bookmark's note is kept, and never in what a log could hold`() {
        val bookmark = Mappers.bookmark(BookmarkRecord(3u, 1_700_000_000, "Ask\nthe gulls", notedAtEpochS = 1_700_000_100))
        assertEquals("Ask\nthe gulls", bookmark.note)
        val found = Mappers.searchPage(SearchPageRecord(0u, emptyList(), listOf(SearchMatchRecord(3u, 1u, "Ask the ", "gulls", ""))))
        for (text in listOf("$bookmark", "$found")) assertFalse(text, "gulls" in text || "Ask" in text)
    }

    @Test
    fun `the device that made a backup`() {
        val devices = BackupDeviceRecord.entries.map { Mappers.backupSummary(BackupSummaryRecord(1, it, 5u, 7u, 0u, 0u, true)).device }
        assertEquals(listOf(BackupDevice.Computer, BackupDevice.Phone, BackupDevice.Other), devices)
    }
}
