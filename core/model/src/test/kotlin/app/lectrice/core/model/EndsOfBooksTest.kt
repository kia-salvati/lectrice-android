package app.lectrice.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The end of a book, for everything that a book can end in and for each setting of "read aloud". A row goes by what the core says of the saved
 * place, card, reader and player go by what is read in which order: they have to say the same. The file is what the core said (`ends_of_books.rs`).
 */
class EndsOfBooksTest {
    private class Place(val id: Int, val reading: ReadingProgress)

    private class End(val name: String, val sentenceCount: Int, val orders: Map<ReadAloud, PlaybackOrder>, val places: List<Place>)

    private val ends = cases(JsonReader(checkNotNull(javaClass.getResource("/ends-of-books.json")).readText()).value().map()).map { json ->
        val count = json["sentenceCount"].int()
        // For the order it doesn't matter which sentences stand together.
        val blocks = List(count) { Block(it, BlockKind.Paragraph, null, 1, true, null, listOf(Sentence(it, "The quay is quiet.", 1)), null) }
        val text = Document("d", "The Quay", 1, 1, emptyList(), emptyList(), blocks, lastSentenceId = null)
        val orders = READ_ALOUD.mapValues { (name, _) -> json["orders"].map()[name].list().flatMap { run -> run.list()[0].int()..run.list()[1].int() } }
        val places = cases(json, "places").map { place ->
            val (words, cues, skipped, footnotes) = place["left"].list().map { part -> part.list().map { it.int().toLong() }.let { ReadingLength(it[0], it[1], it[2], it[3]) } }
            Place(place["id"].int(), ReadingProgress(place["isFinished"] as Boolean, ReadingParts(words, cues, skipped, footnotes)))
        }
        End("$count sentences, ${json["end"]}", count, orders.map { (name, ids) -> READ_ALOUD.getValue(name) to PlaybackOrder(ids, text) }.toMap(), places)
    }

    private fun forEachPlace(check: (at: String, end: End, readAloud: ReadAloud, order: PlaybackOrder, place: Place) -> Unit) {
        for (end in ends) for ((readAloud, order) in end.orders) for (place in end.places) check("${end.name}, $readAloud, at ${place.id}", end, readAloud, order, place)
    }

    private fun book(end: End, place: Place) = DocumentSummary("d", "The Quay", "quay.pdf", 1, end.sentenceCount, 0, 0, place.id, reading = place.reading)

    /** What still comes for this listener, by the order alone: the truth for all of them. */
    private fun PlaybackOrder.hasMoreAfter(place: Place) = sentenceIds.any { it > place.id }

    @Test
    fun `at the last sentence that is read the core says finished, with every setting`() {
        for (end in ends) for ((readAloud, order) in end.orders) {
            val last = end.places.single { it.id == order.lastSentenceId }
            assertEquals("${end.name}, $readAloud", BookProgress.Finished, BookProgress.of(book(end, last)))
        }
    }

    @Test
    fun `where the order is known the book is finished if nothing that is read comes any more, and only then`() = forEachPlace { at, end, _, order, place ->
        assertEquals(at, !order.hasMoreAfter(place), BookProgress.of(book(end, place), order.lastSentenceId) == BookProgress.Finished)
    }

    @Test
    fun `a row asks for the order wherever the core alone would say something else`() = forEachPlace { at, end, readAloud, order, place ->
        val byTheCore = BookProgress.of(book(end, place)) == BookProgress.Finished
        if (byTheCore == order.hasMoreAfter(place)) assertTrue(at, place.reading.isNearAnEnd(readAloud, end.sentenceCount))
    }

    @Test
    fun `the player starts at the next sentence, and at the end when there is none`() = forEachPlace { at, _, _, order, place ->
        assertEquals(at, order.sentenceIds.firstOrNull { it >= place.id } ?: order.lastSentenceId, order.startingSentenceId(place.id))
    }

    private companion object {
        val READ_ALOUD = mapOf(
            "text" to ReadAloud(),
            "skipped" to ReadAloud(skippedBlocks = true),
            "footnotes" to ReadAloud(footnotes = true),
            "all" to ReadAloud(skippedBlocks = true, footnotes = true),
        )
    }
}

@Suppress("UNCHECKED_CAST")
private fun Any?.map() = this as Map<String, Any?>

@Suppress("UNCHECKED_CAST")
private fun Any?.list() = this as List<Any?>
