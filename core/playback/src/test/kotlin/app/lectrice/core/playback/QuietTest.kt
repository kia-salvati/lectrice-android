package app.lectrice.core.playback

import app.lectrice.core.model.Block
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.PauseKind
import app.lectrice.core.model.PlaybackSpeed
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.shadows.ShadowAudioTrack
import uniffi.lectrice_ffi.SpeakArgs
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.sin

/**
 * How long it really is quiet between two sentences, in what the player hands to the phone's sound output. A clip here is a tone with the quiet that
 * the core's clips have around their words, and the pause that the core adds.
 */
internal class QuietTest : PlayerTest() {
    private val pauses = sharedCases("pauses.json")
    private val inTheClips = pauses.getJSONObject("inTheClips")

    /** Title, two sentences, a paragraph, a title and so on: every kind of pause comes after some of them. */
    private val text = book("a").run {
        val kinds = List(SENTENCES) { if (it % 5 == 0) BlockKind.Heading else BlockKind.Paragraph }
        // Two sentences in every block.
        copy(blocks = blocks.chunked(2).mapIndexed { index, (first, second) -> Block(index, kinds[index], null, first.pageIndex, true, null, listOf(first, second).map { it.sentences.single() }, null) })
    }

    private fun kindAfter(sentenceId: Int) = PauseKind.between(text.blocks[sentenceId / 2], text.blocks[(sentenceId + 1) / 2])

    private fun clip(args: SpeakArgs): ByteArray {
        val before = samples(inTheClips.getLong("before"))
        val after = samples(inTheClips.getLong("after") + speech.pauseMs(args))
        return wav(ShortArray(before + TONE + after) { at -> if (at in before until before + TONE) tone(at) else 0 })
    }

    private fun samples(ms: Long) = (ms * SAMPLE_RATE / 1_000).toInt()

    /** Never quiet for more than one sample. */
    private fun tone(at: Int): Short = (12_000 * sin(at * 0.7) + 2_000).toInt().toShort()

    /** What came to the sound output: the lengths of the quiet parts between tones, in ms. */
    private fun quietMs(written: ConcurrentLinkedQueue<ByteArray>): List<Double> {
        val all = written.flatMap { bytes -> ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { shorts -> List(shorts.remaining()) { shorts.get(it) } } }
        val loud = all.indices.filter { abs(all[it].toInt()) > LOUD }
        return loud.zipWithNext { one, next -> next - one }.filter { it > samples(20) }.map { it * 1_000.0 / SAMPLE_RATE }
    }

    private fun listen(style: PauseStyle, speed: PlaybackSpeed): List<Double> {
        val written = ConcurrentLinkedQueue<ByteArray>()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, _ -> written += bytes }
        settings.update { it.copy(pauses = style, speed = speed) }
        settle()
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            listenTo("a", 0) { text }
            until("sentence $LAST") {
                passTime(20)
                (sentence ?: 0) > LAST
            }
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
        stop()
        return quietMs(written).take(LAST)
    }

    @Test
    fun `it is as quiet as the core's table says, at every speed`() {
        useVoice("a")
        library.texts["a"] = text
        speech.pauseMs = { args -> PauseStyle.entries[args.pauses.ordinal].addedMs(kindAfter(args.sentenceId.toInt())) }
        speech.instead = ::clip
        val quiet = pauses.getJSONObject("quietMs")
        for (style in PauseStyle.entries) for (speed in listOf(PlaybackSpeed.X1, PlaybackSpeed.MAX)) {
            val expected = (0 until LAST).map { quiet.getJSONObject(style.id).getInt(kindAfter(it).name.lowercase()) / speed.rate.toDouble() }
            val heard = listen(style, speed)
            assertEquals("$style at ${speed.label}: $heard", expected.size, heard.size)
            for ((what, found) in expected.zip(heard)) assertEquals("$style at ${speed.label}: $expected but $heard", what, found, MOST_OFF_MS)
        }
    }

    private companion object {
        const val TONE = SAMPLE_RATE / 2
        const val LOUD = 300
        const val LAST = 12

        /** Making it faster works on short pieces of the sound. */
        const val MOST_OFF_MS = 12.0
    }
}
