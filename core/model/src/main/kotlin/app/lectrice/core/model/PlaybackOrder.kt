package app.lectrice.core.model

/**
 * What playback reads, in order, for one setting of "Read code & tables aloud". The ids come from the core's
 * `playback_order` (the one source for the player, read-ahead and export; silent sentences aren't in it); this class adds the
 * lookups the UI needs. Lengths use the shown text (README §4.7), which is as long as the spoken one but for a sentence in a thousand.
 */
class PlaybackOrder(val sentenceIds: List<Int>, document: Document) {
    private val positionOf: Map<Int, Int> = sentenceIds.withIndex().associate { (position, id) -> id to position }

    /** Block index of every sentence in the document, cues included. */
    private val blockIndexOfAny: Map<Int, Int>
    private val sentenceById: Map<Int, Sentence>

    /** From the start of sentenceIds[i] to the end; one more at the end: nothing. */
    private val lengthFrom: Array<ReadingLength>

    init {
        val blockIndex = HashMap<Int, Int>()
        val sentences = HashMap<Int, Sentence>()
        document.blocks.forEachIndexed { index, block ->
            block.sentences.forEach { blockIndex[it.id] = index; sentences[it.id] = it }
            block.cue?.let { blockIndex[it.id] = index; sentences[it.id] = it }
        }
        blockIndexOfAny = blockIndex
        sentenceById = sentences
        lengthFrom = Array(sentenceIds.size + 1) { ReadingLength() }
        for (i in sentenceIds.indices.reversed()) lengthFrom[i] = lengthFrom[i + 1] + ReadingLength.of(sentences[sentenceIds[i]]?.text.orEmpty(), pauseAfter(document, i))
    }

    /** Null: nothing is read after it. */
    private fun pauseAfter(document: Document, position: Int): PauseKind? {
        val block = blockIndexOfAny[sentenceIds[position]] ?: return null
        val next = sentenceIds.getOrNull(position + 1)?.let(blockIndexOfAny::get) ?: return null
        return PauseKind.between(document.blocks[block], document.blocks[next])
    }

    val isEmpty: Boolean get() = sentenceIds.isEmpty()

    fun contains(sentenceId: Int): Boolean = sentenceId in positionOf

    fun positionOf(sentenceId: Int): Int? = positionOf[sentenceId]

    fun blockIndexOf(sentenceId: Int): Int? = blockIndexOfAny[sentenceId]

    fun sentence(sentenceId: Int): Sentence? = sentenceById[sentenceId]

    /** First playable sentence in this block or a later one. */
    fun firstPlayableFromBlock(blockIndex: Int): Int? = sentenceIds.firstOrNull { (blockIndexOfAny[it] ?: -1) >= blockIndex }

    /** Itself if playable, else the first playable one at or after it (by id, then by block). */
    fun resolvePlayable(sentenceId: Int): Int? {
        if (sentenceId in positionOf) return sentenceId
        val nextById = sentenceIds.firstOrNull { it > sentenceId }
        val blockIndex = blockIndexOfAny[sentenceId] ?: return nextById
        val fromBlock = firstPlayableFromBlock(blockIndex)
        return listOfNotNull(nextById, fromBlock).minOrNull()
    }

    /** The saved sentence (resolved), else the first playable one; null if nothing is playable. */
    fun startingSentenceId(lastSentenceId: Int?): Int? = lastSentenceId?.let(::resolvePlayable) ?: sentenceIds.firstOrNull()

    /** The playable sentence [offset] steps away, or null past either end. */
    fun stepFrom(sentenceId: Int, offset: Int): Int? {
        val position = positionOf[sentenceId] ?: return null
        return sentenceIds.getOrNull(position + offset)
    }

    /** The place of any sentence in the playing order: one that isn't read counts as the next one that is. */
    fun positionNear(sentenceId: Int): Int = positionOfAny(sentenceId) ?: sentenceIds.size

    val lastSentenceId: Int? get() = sentenceIds.lastOrNull()

    /** The saved place is the last sentence read aloud, or past it (a caption or code block that isn't read). */
    fun isFinishedAt(savedSentenceId: Int?): Boolean {
        val last = lastSentenceId ?: return false
        return savedSentenceId != null && savedSentenceId >= last
    }

    /** Listening seconds from the start of [fromSentenceId] to the start of [toSentenceId] (null = the end of the book); 0 when that isn't after it. */
    fun secondsBetween(fromSentenceId: Int, toSentenceId: Int?, pace: ListeningPace): Double =
        pace.file?.secondsBetween(fromSentenceId, toSentenceId, pace.speed) ?: lengthBetween(fromSentenceId, toSentenceId).seconds(pace)

    /** Seconds of the clips that the cache has for these sentences: speech alone, as the pauses are added when it is heard. */
    fun clipSecondsBetween(fromSentenceId: Int, toSentenceId: Int): Double = lengthBetween(fromSentenceId, toSentenceId).chars / PauseStyle.OF_THE_CLIPS.charsPerSecond

    private fun lengthBetween(fromSentenceId: Int, toSentenceId: Int?): ReadingLength {
        val from = positionNear(fromSentenceId)
        val to = toSentenceId?.let(::positionNear) ?: sentenceIds.size
        return if (to > from) lengthFrom[from] - lengthFrom[to] else ReadingLength()
    }

    /** Listening seconds from the start of this sentence to the end of the book, as [ReadingProgress.secondsLeft] counts them, too. */
    fun secondsLeft(sentenceId: Int, pace: ListeningPace): Double = secondsBetween(sentenceId, null, pace)

    private fun positionOfAny(sentenceId: Int): Int? = resolvePlayable(sentenceId)?.let(positionOf::get)
}
