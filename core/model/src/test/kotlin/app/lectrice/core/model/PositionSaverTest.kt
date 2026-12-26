package app.lectrice.core.model

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PositionSaverTest {
    private class RecordingLibrary(private val writeMs: Long = 0) : LibraryRepository by NotUsed {
        val saves = mutableListOf<Pair<String, Int>>()
        val listened = mutableListOf<Boolean>()
        var refusal: ErrorName? = null
        var onDisk: BookPlace? = null
        var isReadable = true

        override suspend fun overview(documentId: String): DocumentOverview {
            if (!isReadable) throw LectriceError(ErrorName.StorageFailed)
            return DocumentOverview(DocumentSummary(documentId, "Paper boats", "boats.pdf", 1, 1, 0, 0, onDisk?.sentenceId, listenedAtMs = onDisk?.heardAtMs), isOutdated = false)
        }

        override suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean) {
            delay(writeMs)
            refusal?.let { throw LectriceError(it) }
            saves += documentId to sentenceId
            this.listened += listened
        }
    }

    @Test
    fun aSentenceIsSavedAsSoonAsItStarts() = runTest {
        val library = RecordingLibrary()
        val saver = PositionSaver(library, backgroundScope)
        saver.playingAt("d", 1, HEARD_AT)
        runCurrent()
        assertEquals(listOf("d" to 1), library.saves)

        advanceTimeBy(1_001)
        saver.playingAt("d", 2, HEARD_AT)
        runCurrent()
        assertEquals(listOf("d" to 1, "d" to 2), library.saves)
    }

    @Test
    fun quickSkipsAreSavedOncePerIntervalWithTheLastId() = runTest {
        val library = RecordingLibrary()
        val saver = PositionSaver(library, backgroundScope)
        (1..9).forEach {
            saver.playingAt("d", it, HEARD_AT)
            advanceTimeBy(100)
            runCurrent()
        }
        assertEquals(listOf("d" to 1), library.saves)
        advanceTimeBy(101)
        runCurrent()
        assertEquals(listOf("d" to 1, "d" to 9), library.saves)
    }

    @Test
    fun theSameSentenceIsWrittenOnceHoweverLongItPlays() = runTest {
        val library = RecordingLibrary()
        val saver = PositionSaver(library, backgroundScope)
        repeat(3) {
            saver.playingAt("d", 4, HEARD_AT)
            advanceTimeBy(5_000)
            runCurrent()
        }
        assertEquals(listOf("d" to 4), library.saves)
    }

    @Test
    fun aSlowWriteNeverLandsAfterANewerPlaceAndEveryBookKeepsItsOwn() = runTest {
        val library = RecordingLibrary(writeMs = 3_000)
        val saver = PositionSaver(library, backgroundScope)
        saver.playingAt("d", 1, HEARD_AT)
        runCurrent()
        saver.saveNow("d", 2, HEARD_AT)
        saver.saveNow("other", 7, HEARD_AT)
        saver.saveNow("d", 3, HEARD_AT)
        advanceTimeBy(20_000)
        assertEquals(listOf("d" to 1, "d" to 3, "other" to 7), library.saves)
    }

    /** The app can be killed at any moment; the place on disk is then the sentence that was playing. */
    @Test
    fun whateverMomentTheAppIsKilledTheSavedPlaceIsTheSentencePlaying() = runTest {
        val library = RecordingLibrary(writeMs = WRITE_MS)
        val saver = PositionSaver(library, backgroundScope)
        for (sentence in 1..5) {
            saver.playingAt("d", sentence, HEARD_AT)
            advanceTimeBy(WRITE_MS + 1)
            repeat(30) {
                assertEquals("d" to sentence, library.saves.last())
                advanceTimeBy(100)
            }
        }
    }

    @Test
    fun saveNowFlushesAtOnceAndSkipsRepeats() = runTest {
        val library = RecordingLibrary()
        val saver = PositionSaver(library, backgroundScope)
        saver.playingAt("d", 4, HEARD_AT)
        saver.saveNow("d", 5, HEARD_AT)
        advanceTimeBy(1_001)
        saver.saveNow("d", 5, HEARD_AT)
        runCurrent()
        assertEquals(listOf("d" to 5), library.saves)
    }

    @Test
    fun aFullPhoneIsNamedUntilAPlaceIsSavedAgainAndTheRefusedOneIsTriedAgain() = runTest {
        val library = RecordingLibrary().apply { refusal = ErrorName.StorageFull }
        val saver = PositionSaver(library, backgroundScope)
        saver.playingAt("d", 4, HEARD_AT)
        runCurrent()
        assertEquals(ErrorName.StorageFull, saver.problem.value)

        library.refusal = null
        saver.saveNow("d", 4, HEARD_AT)
        runCurrent()
        assertEquals(null to listOf("d" to 4), saver.problem.value to library.saves)
    }

    @Test
    fun aPauseAtTheSameSentenceIsWrittenWithItsNewTimeAndOnlyOnce() = runTest {
        val library = RecordingLibrary()
        val saver = PositionSaver(library, backgroundScope)
        saver.opened("d", 5, heardAtMs = 1_000)
        saver.saveNow("d", 5, heardAtMs = 1_000)
        runCurrent()
        assertEquals("opened and closed: an hour later it was still heard then", emptyList<Any>(), library.saves)

        saver.saveNow("d", 5, heardAtMs = 9_000)
        saver.saveNow("d", 5, heardAtMs = 9_000)
        runCurrent()
        assertEquals(listOf("d" to 5), library.saves)

        saver.saveNow("d", 5, heardAtMs = null)
        runCurrent()
        assertEquals("moved away and back in silence", listOf(true, false), library.listened)
    }

    /** Read when the book was opened, and as old as that. */
    private val document = Document("d", "Paper boats", 1, 1, emptyList(), emptyList(), emptyList(), lastSentenceId = 3, listenedAtMs = 300)

    @Test
    fun theNewestPlaceIsTheOneThatIsStillBeingWritten() = runTest {
        val library = RecordingLibrary(writeMs = 3_000).apply { onDisk = BookPlace(4, 400) }
        val saver = PositionSaver(library, backgroundScope)
        assertEquals(BookPlace(4, 400), saver.newest(document))
        saver.saveNow("d", 8, heardAtMs = 800)
        assertEquals("not begun", BookPlace(8, 800), saver.newest(document))
        advanceTimeBy(1_000)
        assertEquals("on its way", BookPlace(8, 800), saver.newest(document))
        saver.saveNow("d", 8, heardAtMs = 800)
        advanceTimeBy(3_000)
        assertEquals("written, and nothing was left to write", listOf("d" to 8), library.saves)
    }

    @Test
    fun aPlaceThatWasMovedSinceItWasWrittenCounts() = runTest {
        val library = RecordingLibrary()
        val saver = PositionSaver(library, backgroundScope)
        saver.saveNow("d", 8, heardAtMs = 800)
        runCurrent()
        library.onDisk = BookPlace(30, 3_000)
        assertEquals("by a backup", BookPlace(30, 3_000), saver.newest(document))
        library.onDisk = null
        assertEquals("the book was removed for good, and its PDF was added again", null, saver.newest(document))
    }

    @Test
    fun aPlaceThatThePhoneHadNoRoomForIsStillKnownAndTriedAgain() = runTest {
        val library = RecordingLibrary().apply { refusal = ErrorName.StorageFull }
        val saver = PositionSaver(library, backgroundScope)
        saver.saveNow("d", 8, heardAtMs = 800)
        runCurrent()
        assertEquals(BookPlace(8, 800), saver.newest(document))
        saver.opened("d", 8, heardAtMs = 800)
        library.refusal = null
        saver.saveNow("d", 8, heardAtMs = 800)
        runCurrent()
        assertEquals(listOf("d" to 8), library.saves)
    }

    @Test
    fun aPlaceOfABookThatIsGoneIsForgotten() = runTest {
        val library = RecordingLibrary().apply { refusal = ErrorName.DocumentNotFound }
        val saver = PositionSaver(library, backgroundScope)
        saver.saveNow("d", 8, heardAtMs = 800)
        runCurrent()
        assertEquals(null, saver.newest(document))
    }

    @Test
    fun withoutAnAnswerTheDocumentKnowsThePlace() = runTest {
        val library = RecordingLibrary().apply { isReadable = false }
        assertEquals(BookPlace(3, 300), PositionSaver(library, backgroundScope).newest(document))
    }

    @Test
    fun aBookThatIsOpenedAgainWhileItsPlaceIsWrittenKeepsIt() = runTest {
        val library = RecordingLibrary(writeMs = 3_000)
        val saver = PositionSaver(library, backgroundScope)
        saver.saveNow("other", 1, HEARD_AT)
        saver.saveNow("d", 8, heardAtMs = 800)
        saver.opened("d", 8, heardAtMs = 800)
        advanceTimeBy(10_000)
        assertEquals(listOf("other" to 1, "d" to 8), library.saves)
    }

    /** Whoever removes the book waits for this, also when the write has begun already. */
    @Test
    fun aBookIsLeftOnlyWhenItsPlaceIsWritten() = runTest {
        for (headStartMs in listOf(0L, 1_000L)) {
            val library = RecordingLibrary(writeMs = 3_000)
            val saver = PositionSaver(library, backgroundScope)
            saver.saveNow("d", 8, heardAtMs = 800)
            advanceTimeBy(headStartMs)
            val leaving = launch { saver.leave("d") }
            advanceTimeBy(1_000)
            assertEquals(false, leaving.isCompleted)
            leaving.join()
            assertEquals(listOf("d" to 8), library.saves)
        }
    }

    @Test
    fun nothingIsWrittenOrKnownOfABookThatWasLeft() = runTest {
        val library = RecordingLibrary().apply { refusal = ErrorName.StorageFull }
        val saver = PositionSaver(library, backgroundScope)
        saver.playingAt("d", 8, heardAtMs = 800)
        saver.leave("d")
        library.refusal = null
        saver.saveNow("other", 1, HEARD_AT)
        advanceTimeBy(5_000)
        assertEquals(listOf("other" to 1), library.saves)
        assertEquals("removed for good, and added again", null, saver.newest(document))
    }
}

/** Any moment: these tests ask only which place is written. */
private const val HEARD_AT = 1_000L

/** What a write to disk takes. */
private const val WRITE_MS = 20L

/** A repository whose calls fail: tests override only what they use. */
object NotUsed : LibraryRepository {
    override suspend fun listRecent(limit: Int, offset: Int) = error("unused")
    override suspend fun describe(source: PdfSource) = error("unused")
    override suspend fun importPdf(source: PdfSource, info: PdfInfo) = error("unused")
    override suspend fun getDocument(documentId: String, markOpened: Boolean) = error("unused")
    override suspend fun figureImage(documentId: String, imageId: String) = error("unused")
    override suspend fun overview(documentId: String) = error("unused")
    override suspend fun listDamaged() = error("unused")
    override suspend fun countWaiting() = error("unused")
    override suspend fun forgetWaiting() = error("unused")
    override suspend fun playbackOrder(documentId: String, readAloud: ReadAloud) = error("unused")
    override suspend fun savePosition(documentId: String, sentenceId: Int, listened: Boolean) = error("unused")
    override suspend fun rename(documentId: String, title: String?) = error("unused")
    override suspend fun removeDocument(documentId: String) = error("unused")
    override suspend fun restoreDocument(documentId: String) = error("unused")
    override suspend fun purgeRemoved(deleteExportsFor: List<String>) = error("unused")
    override suspend fun clearDocumentAudio(documentId: String) = error("unused")
    override suspend fun storageUsage() = error("unused")
    override suspend fun clearAudioCache() = error("unused")
}
