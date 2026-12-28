package app.lectrice.feature.reader

import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.Document
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PlaybackOrder
import app.lectrice.core.model.PlaybackState
import app.lectrice.core.model.PrepareScope
import app.lectrice.core.model.Sentence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreparePresenterTest {
    private val prepares = FakePrepares()

    @Test
    fun `as much as fits leaves the reserve of the cache free`() {
        val document = longBook()
        val order = PlaybackOrder(document.blocks.flatMap { block -> block.sentences.map { it.id } }, document)
        val playing = PlaybackState(documentId = document.id, currentSentenceId = 10)
        assertTrue(PreparePresenter(document.id, prepares, FakeModels(slowPhone = true), FakeHelper()) { 0L }.prepare(document, order, playing, PrepareScope.AsMuchAsFits))

        val request = prepares.requests.single()
        assertEquals(10, request.fromSentence)
        // The clips have the whole commas in them, as Long lets them be heard: that is how fast they are read.
        val bytes = (request.toSentence - 10 + 1L) * SENTENCE_CHARS / PauseStyle.Long.charsPerSecond * BYTES_PER_SECOND
        val reserve = CACHE_BYTES - bytes
        assertTrue("reserve ${reserve / MB} MB", reserve / MB in 99.0..101.0)
    }

    /** Invented, and longer than the cache has room for. */
    private fun longBook(): Document {
        val blocks = List(1_000) { block -> Block(block, BlockKind.Paragraph, null, 0, true, null, List(5) { Sentence(block * 5 + it, "x".repeat(SENTENCE_CHARS), 0) }, null) }
        return inventedDocument().copy(blocks = blocks, toc = emptyList())
    }

    private companion object {
        const val SENTENCE_CHARS = 100
        const val MB = 1_048_576.0
        const val CACHE_BYTES = 1024 * MB
        /** 16 bit, 24 kHz. */
        const val BYTES_PER_SECOND = 48_000
    }
}
