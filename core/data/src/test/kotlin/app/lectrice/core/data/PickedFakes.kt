package app.lectrice.core.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

/** Short enough for a test, long enough for a slow build machine. */
internal val TEST_LIMITS = ForeignLimits(openMs = 300, pieceMs = 300)

/** A file of another app that answers, fails or hangs as it is told. */
internal class FakePickedFile(content: ByteArray? = null) : PickedFile {
    /** Null once it is deleted. */
    @Volatile var content: ByteArray? = content ?: ByteArray(0)
    /** Null: what is there. */
    var reportedSize: Long? = null
    var failingRead: Exception? = null
    /** Each is used up by one attempt to write; the file is empty by then. */
    val failingWrites = ArrayDeque<Exception>()
    var hangsOnRead = false
    var hangsOnWrite = false
    var writes = 0
        private set

    override fun input(): InputStream {
        if (hangsOnRead) hang()
        failingRead?.let { throw it }
        return ByteArrayInputStream(content ?: throw IOException("deleted"))
    }

    override fun output(): OutputStream {
        writes++
        content = ByteArray(0)
        if (hangsOnWrite) hang()
        val failure = failingWrites.removeFirstOrNull()
        return object : ByteArrayOutputStream() {
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                super.write(bytes, offset, if (failure == null) length else length / 2)
                content = toByteArray()
                if (failure != null) throw failure
            }
        }
    }

    override fun size(): Long? = reportedSize ?: content?.size?.toLong()

    override fun delete() {
        content = null
    }

    private fun hang(): Nothing {
        CountDownLatch(1).await()
        error("never")
    }
}
