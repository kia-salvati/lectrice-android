package app.lectrice.core.data

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import app.lectrice.core.model.AudiobookKind
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.TimedSentence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowStorageManager
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** When the core has to match an audiobook with its book again. Here it is only asked, and fails. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [AudiobookMatchTest.NotForLong::class, AudiobookMatchTest.Room::class])
class AudiobookMatchTest {
    private val app = RuntimeEnvironment.getApplication()
    private val file = File(app.filesDir, "a.m4b").apply { writeBytes(ByteArray(100)) }
    private val timeline = AudiobookTimeline(AudiobookMode.Sentences, fileSpeedPercent = 100, durationMs = 2_000, listOf(TimedSentence(0, 0, 2_000)))

    private val asked = AtomicInteger()
    private var mayAnswer = CountDownLatch(0)
    private var onAsk: () -> Unit = {}

    private val core = RustCore(
        object : ContextWrapper(app) {
            override fun getFilesDir(): File {
                asked.incrementAndGet()
                mayAnswer.await()
                onAsk()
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

    // ===== a file from another app, which is copied first =====

    private val copies = File(app.filesDir, "lectrice/audiobooks")

    private fun leftBehind() = copies.list().orEmpty().toList()

    /** A sender whose file ends when [onEnd] was called. */
    private fun send(onEnd: () -> Unit = {}): String {
        val uri = Uri.parse("content://sender/b.m4b")
        ShadowContentResolver.registerProviderInternal("sender", Sender(file).apply { attachInfo(app, ProviderInfo().apply { authority = "sender"; exported = true }) })
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            object : ByteArrayInputStream(ByteArray(100)) {
                override fun read(buffer: ByteArray, offset: Int, length: Int) = super.read(buffer, offset, length).also { if (it < 0) onEnd() }
            }
        }
        return uri.toString()
    }

    private fun copied(uri: String) = runCatching { runBlocking { audiobooks.link("b", uri, AudiobookKind.Imported) } }.exceptionOrNull()

    @Test
    fun `a file that can't be matched leaves no copy behind`() {
        assertEquals(ErrorName.FileUnreadable, (copied(send()) as LectriceError).name)
        assertEquals("it was copied", 1 to emptyList<String>(), asked.get() to leftBehind())
    }

    @Test
    fun `whoever leaves while the file is matched or has just been copied leaves no copy behind`() {
        onAsk = { throw CancellationException("left") }
        assertTrue(copied(send()) is CancellationException)
        assertEquals(1 to emptyList<String>(), asked.get() to leftBehind())

        onAsk = {}
        asked.set(0)
        runBlocking {
            launch(Dispatchers.IO) {
                val leave = coroutineContext.job::cancel
                audiobooks.link("b", send(onEnd = { leave(null) }), AudiobookKind.Imported)
            }.join()
        }
        assertEquals("not matched any more", 0 to emptyList<String>(), asked.get() to leftBehind())
    }

    @Test
    fun `what an ended process left is removed, but not a copy that is being made or used`() = runBlocking {
        copies.mkdirs()
        val names = listOf("a.m4b.partial", "b.m4b", "c.m4b.partial")
        names.forEach { File(copies, it).writeBytes(ByteArray(10)) }
        audiobooks.removeLeftovers()
        assertEquals(listOf("b.m4b"), leftBehind())

        mayAnswer = CountDownLatch(1)
        val matching = async(Dispatchers.IO) { copied(send()) }
        withTimeout(WAIT_MS) { while (asked.get() == 0) delay(1) }
        val removal = launch(Dispatchers.IO) { audiobooks.removeLeftovers() }
        delay(200)
        val during = leftBehind().toSet()
        mayAnswer.countDown()
        matching.await()
        removal.join()
        assertEquals(setOf("b.m4b", "b.m4b.partial"), during)
        assertEquals(listOf("b.m4b"), leftBehind())
    }

    /** No file of another app may be read for longer than now, so it is copied. */
    @Implements(ContentResolver::class)
    class NotForLong : ShadowContentResolver() {
        @Implementation
        public override fun takePersistableUriPermission(uri: Uri, modeFlags: Int) = throw SecurityException("not for long")
    }

    @Implements(StorageManager::class)
    class Room : ShadowStorageManager() {
        @Implementation
        fun getUuidForPath(@Suppress("UNUSED_PARAMETER") path: File): UUID = StorageManager.UUID_DEFAULT

        @Implementation
        fun getAllocatableBytes(@Suppress("UNUSED_PARAMETER") volume: UUID): Long = 1_000_000_000
    }

    /** Knows the name and the size. */
    private class Sender(private val file: File) : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, selection: String?, arguments: Array<String>?, order: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>("b.m4b", 100L)) }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, arguments: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, arguments: Array<String>?) = 0
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
