package app.lectrice.core.data

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException

/** A file of another app, read with the patience of [ForeignCalls]. */
class ForeignInput private constructor(private val source: InputStream, private val limits: ForeignLimits, private val stopped: () -> Boolean) : InputStream() {
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toUByte().toInt()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = ForeignCalls.await(limits.pieceMs, stopped) { source.read(buffer, offset, length) }

    /** Not waited for: it says nothing about what was read. On Android it also ends a read that hangs. */
    override fun close() = ForeignCalls.later(source::close)

    companion object {
        /** Null when the other app has no such file. */
        fun open(limits: ForeignLimits, stopped: () -> Boolean, open: () -> InputStream?): InputStream? =
            ForeignCalls.await(limits.openMs, stopped, whenLate = { it?.close() }, open)?.let { ForeignInput(it, limits, stopped) }
    }
}

/** A file of another app, written with the patience of [ForeignCalls]. */
class ForeignOutput private constructor(private val target: OutputStream, private val limits: ForeignLimits, private val stopped: () -> Boolean) : OutputStream() {
    private var isGivenUp = false

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

    override fun write(buffer: ByteArray, offset: Int, length: Int) = wait { target.write(buffer, offset, length) }

    override fun flush() = wait(target::flush)

    /** Waited for: what the other app couldn't keep, it can still say here. */
    override fun close() = if (isGivenUp) ForeignCalls.later(target::close) else wait(target::close)

    private fun wait(call: () -> Unit) {
        try {
            ForeignCalls.await(limits.pieceMs, stopped, call = call)
        } catch (error: CancellationException) {
            isGivenUp = true
            throw error
        } catch (error: NoAnswerException) {
            isGivenUp = true
            throw error
        }
    }

    companion object {
        fun open(limits: ForeignLimits, stopped: () -> Boolean, open: () -> OutputStream?): OutputStream =
            ForeignCalls.await(limits.openMs, stopped, whenLate = { it?.close() }, open)?.let { ForeignOutput(it, limits, stopped) } ?: throw IOException("no output stream")
    }
}
