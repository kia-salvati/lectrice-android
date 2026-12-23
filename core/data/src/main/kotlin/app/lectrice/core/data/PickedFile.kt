package app.lectrice.core.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.InputStream
import java.io.OutputStream

/**
 * A file the person chose in the system's "save" dialog. The dialog makes a new, empty one, or offers an existing one to
 * overwrite. Every call goes to another app and can hang or throw anything: only inside [ForeignCalls].
 */
interface PickedFile {
    fun input(): InputStream?

    /** Empties the file. */
    fun output(): OutputStream?

    /** What the other app says; null when it doesn't know. */
    fun size(): Long?

    fun delete()
}

class ResolverFile(private val resolver: ContentResolver, private val uri: Uri) : PickedFile {
    override fun input(): InputStream? = resolver.openInputStream(uri)

    /** "wt": with "w" the end of a longer older file can stay behind the new one. */
    override fun output(): OutputStream? = resolver.openOutputStream(uri, "wt")

    override fun size(): Long? = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        val column = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (column >= 0 && cursor.moveToFirst() && !cursor.isNull(column)) cursor.getLong(column) else null
    }

    override fun delete() {
        DocumentsContract.deleteDocument(resolver, uri)
    }
}
