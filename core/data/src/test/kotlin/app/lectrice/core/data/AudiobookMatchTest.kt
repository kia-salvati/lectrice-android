package app.lectrice.core.data

import android.app.Application
import android.content.ContextWrapper
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.TimedSentence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** When the core has to match an audiobook with its book again. Here it is only asked, and fails. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AudiobookMatchTest {
    private val app = RuntimeEnvironment.getApplication()
    private val file = File(app.filesDir, "a.m4b").apply { writeBytes(ByteArray(100)) }
    private val timeline = AudiobookTimeline(AudiobookMode.Sentences, fileSpeedPercent = 100, durationMs = 2_000, listOf(TimedSentence(0, 0, 2_000)))

    private val asked = AtomicInteger()
    private var mayAnswer = CountDownLatch(0)

    private val core = RustCore(
        object : ContextWrapper(app) {
            override fun getFilesDir(): File {
                asked.incrementAndGet()
                mayAnswer.await()
                throw LectriceError(ErrorName.FileUnreadable)
            }
        },
        debug = false,
    )

    private val audiobooks = run {
        val folder = File(app.filesDir, "lectrice")
        AudiobookMaps(File(folder, "audiobook-maps")).write("a", timeline, cleanerVersion = 5)
        val link = """{"documentId":"a","uri":"${file.path}","kind":"Imported","mode":"Sentences","sizeBytes":${file.length()},"lastModified":${file.lastModified()}}"""
        File(folder, "audiobooks.json").writeText("[$link]")
        AndroidAudiobookRepository(app, core)
    }

    @Test
    fun `it is matched again for another text and for another file, and else never`() = runBlocking {
        assertEquals(timeline to 0, audiobooks.timeline("a", cleanerVersion = 5) to asked.get())
        assertNull("the times of the old text", audiobooks.timeline("a", cleanerVersion = 21))
        assertEquals("for another text", 1, asked.get())
        file.appendBytes(ByteArray(1))
        assertNull("the times of the old file", audiobooks.timeline("a", cleanerVersion = 5))
        assertEquals("for another file", 2, asked.get())
    }

    @Test
    fun `a book that lost its audiobook meanwhile doesn't get it back`() = runBlocking {
        mayAnswer = CountDownLatch(1)
        val first = async(Dispatchers.IO) { audiobooks.timeline("a", cleanerVersion = 21) }
        withTimeout(WAIT_MS) { while (asked.get() == 0) delay(1) }
        val unlinked = launch(Dispatchers.Unconfined) { audiobooks.unlink("a") }
        val second = async(Dispatchers.IO) { audiobooks.timeline("a", cleanerVersion = 21) }
        // For the second to have read the link before it goes. If it hasn't, there is nothing to match, which is right, too.
        delay(200)
        mayAnswer.countDown()
        unlinked.join()
        assertEquals(null to null, first.await() to second.await())
        assertEquals("matched for the first only", 1, asked.get())
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
