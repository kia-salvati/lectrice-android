package app.lectrice.core.playback

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A file of `shared-cases/` in the core's repo, run by both apps (the root `build.gradle.kts` finds the folder). For tests with Android's own JSON. */
internal fun sharedCases(name: String): JSONObject {
    val folder = checkNotNull(System.getProperty("lectrice.sharedCases")) { "run through Gradle, which knows where the core's shared-cases are" }
    return JSONObject(File(folder, name).readText())
}

internal fun JSONObject.cases(name: String = "cases"): List<JSONObject> = getJSONArray(name).run { List(length(), ::getJSONObject) }

internal fun JSONArray.strings(): List<String> = List(length(), ::getString)

internal fun JSONObject.stringOrNull(name: String): String? = if (isNull(name)) null else getString(name)
