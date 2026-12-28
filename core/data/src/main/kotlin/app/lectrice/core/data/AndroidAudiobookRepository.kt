package app.lectrice.core.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import app.lectrice.core.model.AudiobookFileInfo
import app.lectrice.core.model.AudiobookImport
import app.lectrice.core.model.AudiobookKind
import app.lectrice.core.model.AudiobookLink
import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookRepository
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.IncomingRules
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.TimedSentence
import app.lectrice.core.model.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uniffi.lectrice_ffi.AudiobookModeRecord
import uniffi.lectrice_ffi.AudiobookTimelineRecord
import uniffi.lectrice_ffi.DocumentSummaryRecord
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * File 23 §3.6: links in `filesDir/lectrice/audiobooks.json`, timelines cached in `audiobook-maps/<doc>.json` (ids and
 * times only). The core reads the file through `/proc/self/fd/N`, so a content URI needs no copy. A file picked in the
 * app keeps a persisted read permission; a file another app sent is copied into app storage (its sender is never read
 * again); the app's own exports are read by path.
 */
class AndroidAudiobookRepository(private val context: Context, private val core: RustCore) : AudiobookRepository {
    private val directory = File(context.filesDir, "lectrice")
    private val linksFile = File(directory, LINKS_FILE)
    private val maps = AudiobookMaps(File(directory, MAPS_DIR))
    private val copiesDir = File(directory, COPIES_DIR)
    private val mutex = Mutex()
    private val state = MutableStateFlow(readLinks())

    override val links: StateFlow<Map<String, AudiobookLink>> = state.asStateFlow()

    override suspend fun inspect(uri: String): AudiobookFileInfo = withFile(uri) { path ->
        val file = core.blocking("inspect_audiobook") { it.inspectAudiobook(path) }
        AudiobookFileInfo(file.mapDocumentId, file.durationMs.toLong(), file.chapterCount.toInt(), file.voiceId, file.speedPercent?.toInt())
    }

    override suspend fun link(documentId: String, uri: String, kind: AudiobookKind): AudiobookLink = link(documentId, uri, kind, ownCopy = false)

    /**
     * [ownCopy]: the file came from another app, so it is copied and the sender's URI is never read again. A picked file
     * is copied too when its read permission can't be kept (the link would break at the next start). A copy is matched
     * after it is made: what was checked is what gets played. [mustFollow]: the app picked the book by the file's text,
     * so the file that is kept must follow that book's sentences; chapter titles alone would fit any book.
     */
    private suspend fun link(
        documentId: String,
        uri: String,
        kind: AudiobookKind,
        ownCopy: Boolean,
        mustFollow: Boolean = false,
    ): AudiobookLink = mutex.withLock {
        val (rawName, _, _) = withContext(Dispatchers.IO) { describe(uri) }
        val name = IncomingRules.displayName(rawName, DEFAULT_NAME)
        val needsCopy = kind == AudiobookKind.Imported && (ownCopy || !keepPermission(uri))
        if (!needsCopy) return@withLock keepFile(documentId, uri, kind, name, check(uri, documentId, mustFollow))
        try {
            val staged = copyIn(documentId, uri)
            val record = check(staged.path, documentId, mustFollow)
            // From here to the link nobody can leave: a file without its link would only take room.
            withContext(NonCancellable) { keepFile(documentId, withContext(Dispatchers.IO) { keepCopy(documentId, staged) }, kind, name, record) }
        } finally {
            // Whoever is cancelled has no other moment for it. A copy that was kept has another name by now.
            withContext(NonCancellable + Dispatchers.IO) { stagedCopy(documentId).delete() }
        }
    }

    private suspend fun check(uri: String, documentId: String, mustFollow: Boolean): AudiobookTimelineRecord =
        match(uri, documentId).also { if (mustFollow && it.mode != AudiobookModeRecord.SENTENCES) throw LectriceError(ErrorName.AudiobookOtherBook) }

    private suspend fun keepFile(documentId: String, uri: String, kind: AudiobookKind, name: String, record: AudiobookTimelineRecord): AudiobookLink {
        val (_, size, modified) = withContext(Dispatchers.IO) { describe(uri) }
        return keep(documentId, FileOfLink(uri, kind, name, size, modified, linkedAt = System.currentTimeMillis()), record, cleanerVersion = null)
    }

    private fun stagedCopy(documentId: String) = File(copiesDir, "$documentId$STAGED")

    /** The copies that were being made when the app was ended. One that is being made now is waited for. */
    suspend fun removeLeftovers() = mutex.withLock {
        withContext(Dispatchers.IO) { copiesDir.listFiles { file -> file.name.endsWith(STAGED) }.orEmpty().forEach { it.delete() } }
    }

    private class FileOfLink(val uri: String, val kind: AudiobookKind, val name: String, val size: Long, val modified: Long, val linkedAt: Long)

    private suspend fun match(uri: String, documentId: String): AudiobookTimelineRecord =
        withFile(uri) { path -> core.blocking("match_audiobook") { it.matchAudiobook(path, documentId) } }

    /** [cleanerVersion]: of the text that the file was matched with; null if nobody has told. */
    private suspend fun keep(documentId: String, file: FileOfLink, record: AudiobookTimelineRecord, cleanerVersion: Int?): AudiobookLink {
        val link = AudiobookLink(
            documentId = documentId,
            uri = file.uri,
            kind = file.kind,
            mode = mode(record.mode),
            remapped = record.remapped,
            matchedPercent = record.matchedPercent.toInt(),
            fileSpeedPercent = record.fileSpeedPercent.toInt(),
            durationMs = record.durationMs.toLong(),
            voiceId = record.voiceId,
            displayName = file.name,
            sizeBytes = file.size,
            lastModified = file.modified,
            linkedAt = file.linkedAt,
        )
        withContext(Dispatchers.IO) {
            maps.write(documentId, timeline(record), cleanerVersion)
            writeLinks(state.value + (documentId to link))
        }
        state.value = state.value + (documentId to link)
        Log.i(SCOPE, "linked doc=$documentId kind=${link.kind} mode=${link.mode} matched=${link.matchedPercent} sentences=${record.sentences.size}")
        return link
    }

    override suspend fun import(uri: String, fromAnotherApp: Boolean): AudiobookImport {
        val info = inspect(uri)
        val documentId = info.mapDocumentId ?: return AudiobookImport.Foreign.also { Log.i(SCOPE, "import: no Lectrice map") }
        val named = suspendRunCatching { core.call("document_overview") { it.documentOverview(documentId).summary } }.getOrNull()
        val summary = named
            ?: followedBook(uri)
            ?: return AudiobookImport.BookMissing.also { Log.i(SCOPE, "import: book not in the library") }
        val link = link(summary.id, uri, AudiobookKind.Imported, ownCopy = fromAnotherApp, mustFollow = named == null)
        return AudiobookImport.Linked(link, summary.title)
    }

    /**
     * A file made from another copy of a library book (saved again, downloaded again) names that copy. The core follows it
     * when it speaks the book's text: most of its sentences in order and at least three different ones. The most recent
     * books are tried first. The file is read once, however many books there are.
     */
    private suspend fun followedBook(uri: String): DocumentSummaryRecord? {
        val books = suspendRunCatching { core.call("list_recent") { it.listRecent(MAX_FOLLOWED_BOOKS.toUInt(), 0u) } }.getOrNull()?.items.orEmpty()
        val followedId = withFile(uri) { path -> core.blocking("follow_audiobook") { it.followAudiobook(path, books.map { book -> book.id }) } }
        Log.i(SCOPE, "import: map names another copy; followed=${followedId != null} tried=${books.size}")
        return books.firstOrNull { it.id == followedId }
    }

    override suspend fun unlink(documentId: String) = mutex.withLock {
        val link = state.value[documentId] ?: return@withLock
        withContext(Dispatchers.IO) {
            maps.delete(documentId)
            writeLinks(state.value - documentId)
        }
        if (link.kind == AudiobookKind.Imported) releasePermission(link.uri)
        withContext(Dispatchers.IO) { File(copiesDir, "$documentId.m4b").delete() }
        state.value = state.value - documentId
        Log.i(SCOPE, "unlinked doc=$documentId")
    }

    override suspend fun timeline(documentId: String, cleanerVersion: Int): AudiobookTimeline? {
        val link = state.value[documentId] ?: return null
        val described = withContext(Dispatchers.IO) { suspendRunCatching { describe(link.uri, ForeignLimits.SMALL_FILE.openMs) }.getOrNull() }
        if (described == null) {
            Log.i(SCOPE, "audiobook file missing doc=$documentId")
            return null
        }
        val (_, size, modified) = described
        val isSameFile = size == link.sizeBytes && modified == link.lastModified
        if (isSameFile) withContext(Dispatchers.IO) { maps.read(documentId, cleanerVersion) }?.let { return it }
        Log.i(SCOPE, "audiobook or text changed, matching again doc=$documentId sameFile=$isSameFile")
        val file = FileOfLink(link.uri, link.kind, link.displayName, size, modified, link.linkedAt)
        return suspendRunCatching { matchAgain(documentId, file, cleanerVersion) }.getOrNull()
    }

    /** Null: the book has another file by now, or none. */
    private suspend fun matchAgain(documentId: String, file: FileOfLink, cleanerVersion: Int): AudiobookTimeline? = mutex.withLock {
        if (state.value[documentId]?.uri != file.uri) return@withLock null
        keep(documentId, file, match(file.uri, documentId), cleanerVersion)
        maps.read(documentId, cleanerVersion)
    }

    override suspend fun canRead(uri: String): Boolean = withContext(Dispatchers.IO) { suspendRunCatching { describe(uri, ForeignLimits.SMALL_FILE.openMs) }.isSuccess }

    // ---- Files ------------------------------------------------------------------------------------------------------

    /** Opens [uri] (a content URI or a path) and hands the core a path it can read. */
    private suspend fun <T> withFile(uri: String, block: (String) -> T): T = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        if (parsed.scheme == null || parsed.scheme == ContentResolver.SCHEME_FILE) {
            val path = parsed.path ?: uri
            if (!File(path).isFile) throw LectriceError(ErrorName.FileUnreadable)
            return@withContext block(path)
        }
        val descriptor = askForFile(ForeignLimits.LARGE_FILE.openMs, whenLate = { it?.close() }) { context.contentResolver.openFileDescriptor(parsed, "r") }
            ?: throw LectriceError(ErrorName.FileUnreadable)
        descriptor.use { pfd: ParcelFileDescriptor -> block("/proc/self/fd/${pfd.fd}") }
    }

    /** Another app's provider can answer with any exception or a cursor of another shape, or not at all. */
    private suspend fun <T> askForFile(limitMs: Long, whenLate: (T) -> Unit = {}, call: () -> T): T = try {
        ForeignCalls.ask(limitMs, whenLate, call)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        throw error as? LectriceError ?: LectriceError(ErrorName.FileUnreadable, error)
    }

    /** (display name, size, last modified) of a content URI or a path; throws when it's gone. */
    private suspend fun describe(uri: String, limitMs: Long = ForeignLimits.LARGE_FILE.openMs): Triple<String, Long, Long> {
        val parsed = Uri.parse(uri)
        if (parsed.scheme == null || parsed.scheme == ContentResolver.SCHEME_FILE) {
            val file = File(parsed.path ?: uri)
            if (!file.isFile) throw LectriceError(ErrorName.FileUnreadable)
            return Triple(file.name, file.length(), file.lastModified())
        }
        return askForFile(limitMs) {
            var name = parsed.lastPathSegment.orEmpty()
            var size = -1L
            context.contentResolver.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.let { name = it }
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            } ?: throw LectriceError(ErrorName.FileUnreadable)
            // Proves the file is still readable (a revoked permission or a deleted file throws here).
            context.contentResolver.openFileDescriptor(parsed, "r")?.use { pfd -> if (size < 0) size = pfd.statSize } ?: throw LectriceError(ErrorName.FileUnreadable)
            Triple(name, size, 0L)
        }
    }

    /** True when [uri] stays readable after a restart: a path, or a content URI whose read permission could be kept. */
    private fun keepPermission(uri: String): Boolean {
        val parsed = Uri.parse(uri)
        if (parsed.scheme != ContentResolver.SCHEME_CONTENT) return true
        return runCatching { context.contentResolver.takePersistableUriPermission(parsed, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            .onFailure { Log.i(SCOPE, "no persistable permission, copying the file into app storage") }
            .isSuccess
    }

    private suspend fun copyIn(documentId: String, uri: String): File = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext().job
        copyIn(documentId, uri, stopped = { !job.isActive })
    }

    /**
     * Copies the file to `filesDir/lectrice/audiobooks/<doc>.m4b.partial`. The sender's size is not trusted: the copy
     * stops at [MAX_COPY_BYTES] and leaves [SPACE_MARGIN_BYTES] free.
     */
    private fun copyIn(documentId: String, uri: String, stopped: () -> Boolean): File {
        val partial = stagedCopy(documentId)
        copiesDir.mkdirs()
        val storage = context.getSystemService(StorageManager::class.java)
        val room = storage.getAllocatableBytes(storage.getUuidForPath(context.filesDir)) - SPACE_MARGIN_BYTES
        try {
            val input = ForeignInput.open(ForeignLimits.LARGE_FILE, stopped) { context.contentResolver.openInputStream(Uri.parse(uri)) } ?: throw LectriceError(ErrorName.FileUnreadable)
            val bytes = input.use { source -> partial.outputStream().use { CappedCopy.copy(source, it, minOf(MAX_COPY_BYTES, room)) } }
            Log.i(SCOPE, "copied doc=$documentId bytes=$bytes")
            return partial
        } catch (error: Exception) {
            partial.delete()
            throw when (error) {
                is LectriceError, is CancellationException -> error
                is TooLargeException -> LectriceError(if (error.maxBytes < MAX_COPY_BYTES) ErrorName.StorageFull else ErrorName.UploadTooLarge, error)
                is IOException -> LectriceError(if (CoreLibraryRepository.isOutOfSpace(error)) ErrorName.StorageFull else ErrorName.FileUnreadable, error)
                // A provider can throw anything (SecurityException, IllegalStateException…).
                else -> LectriceError(ErrorName.FileUnreadable, error)
            }
        }
    }

    /** The checked copy becomes the book's file, replacing an earlier copy. */
    private fun keepCopy(documentId: String, staged: File): String {
        val target = File(copiesDir, "$documentId.m4b")
        if (!staged.renameTo(target)) {
            staged.delete()
            throw LectriceError(ErrorName.StorageFailed)
        }
        return target.path
    }

    private fun releasePermission(uri: String) {
        runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun readLinks(): Map<String, AudiobookLink> = runCatching {
        if (!linksFile.isFile) return emptyMap()
        val array = JSONArray(linksFile.readText())
        (0 until array.length()).map { linkFrom(array.getJSONObject(it)) }.associateBy { it.documentId }
    }.getOrElse { error ->
        Log.w(SCOPE, "audiobook links unreadable, starting empty", error)
        emptyMap()
    }

    private fun writeLinks(links: Map<String, AudiobookLink>) {
        directory.mkdirs()
        val array = JSONArray()
        links.values.forEach { array.put(json(it)) }
        val partial = File(directory, "$LINKS_FILE.partial")
        partial.writeText(array.toString())
        if (!partial.renameTo(linksFile)) throw LectriceError(ErrorName.StorageFailed)
    }

    private fun json(link: AudiobookLink): JSONObject = JSONObject()
        .put("documentId", link.documentId).put("uri", link.uri).put("kind", link.kind.name).put("mode", link.mode.name)
        .put("remapped", link.remapped).put("matchedPercent", link.matchedPercent).put("fileSpeedPercent", link.fileSpeedPercent)
        .put("durationMs", link.durationMs).put("voiceId", link.voiceId ?: JSONObject.NULL).put("displayName", link.displayName)
        .put("sizeBytes", link.sizeBytes).put("lastModified", link.lastModified).put("linkedAt", link.linkedAt)

    private fun linkFrom(json: JSONObject) = AudiobookLink(
        documentId = json.getString("documentId"),
        uri = json.getString("uri"),
        kind = AudiobookKind.valueOf(json.getString("kind")),
        mode = AudiobookMode.valueOf(json.getString("mode")),
        remapped = json.optBoolean("remapped"),
        matchedPercent = json.optInt("matchedPercent"),
        fileSpeedPercent = json.optInt("fileSpeedPercent", PERCENT),
        durationMs = json.optLong("durationMs"),
        voiceId = json.optString("voiceId").takeIf { !json.isNull("voiceId") && it.isNotEmpty() },
        displayName = json.optString("displayName"),
        sizeBytes = json.optLong("sizeBytes"),
        lastModified = json.optLong("lastModified"),
        linkedAt = json.optLong("linkedAt"),
    )

    private fun timeline(record: AudiobookTimelineRecord) = AudiobookTimeline(
        mode = mode(record.mode),
        fileSpeedPercent = record.fileSpeedPercent.toInt(),
        durationMs = record.durationMs.toLong(),
        sentences = record.sentences.map { TimedSentence(it.sentenceId.toInt(), it.startMs.toLong(), it.endMs.toLong()) },
    )

    private fun mode(record: AudiobookModeRecord) = when (record) {
        AudiobookModeRecord.SENTENCES -> AudiobookMode.Sentences
        AudiobookModeRecord.CHAPTERS -> AudiobookMode.Chapters
        AudiobookModeRecord.UNALIGNED -> AudiobookMode.Unaligned
    }

    private companion object {
        const val SCOPE = "Audiobooks"
        const val LINKS_FILE = "audiobooks.json"
        const val MAPS_DIR = "audiobook-maps"
        const val COPIES_DIR = "audiobooks"
        const val STAGED = ".m4b.partial"
        const val DEFAULT_NAME = "audiobook.m4b"
        /** A 40-hour book made by Lectrice is about 1.2 GB. */
        const val MAX_COPY_BYTES = 2_000_000_000L
        const val SPACE_MARGIN_BYTES = 200L * 1_000_000
        const val PERCENT = 100
        /** Books tried for a file made from another copy: each is loaded once and compared with the file's map. */
        const val MAX_FOLLOWED_BOOKS = 50
    }
}
