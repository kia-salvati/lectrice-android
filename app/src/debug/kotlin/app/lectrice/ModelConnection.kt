package app.lectrice

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private const val OVERRIDE_FILE = "mock-download"

/**
 * Debug builds only (release builds compile their own version of this file): while `files/mock-download` holds a port,
 * model archives come from a test server on the phone's own 127.0.0.1 (`adb reverse`). Size and SHA-256 are still checked.
 */
fun modelConnection(context: Context): (String) -> HttpURLConnection = { url ->
    val port = File(context.filesDir, OVERRIDE_FILE).takeIf(File::isFile)?.readText()?.trim()?.toIntOrNull()
    val target = URL(url)
    (if (port == null) target else URL("http", "127.0.0.1", port, target.file)).openConnection() as HttpURLConnection
}
