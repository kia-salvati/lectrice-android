package app.lectrice.core.model

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
