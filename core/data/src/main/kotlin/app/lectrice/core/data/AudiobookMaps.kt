package app.lectrice.core.data

import app.lectrice.core.model.AudiobookMode
import app.lectrice.core.model.AudiobookTimeline
import app.lectrice.core.model.TimedSentence
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Where each sentence of a book is in its audiobook, in `<document id>.json` in [folder]: ids and times only. A map belongs to one text of its book:
 * cleaned by other rules, the same number can mean another sentence.
 */
class AudiobookMaps(private val folder: File) {
    private class Kept(val timeline: AudiobookTimeline, val cleanerVersion: Int?)

    private val kept = ConcurrentHashMap<String, Kept>()

    /** Null: there is none for the text that the rules of [cleanerVersion] have made. */
    fun read(documentId: String, cleanerVersion: Int): AudiobookTimeline? =
        (kept[documentId] ?: fromFile(documentId)?.also { kept[documentId] = it })?.takeIf { it.cleanerVersion == cleanerVersion }?.timeline

    /** [cleanerVersion] null: it isn't known which text the book had. */
    fun write(documentId: String, timeline: AudiobookTimeline, cleanerVersion: Int?) {
        folder.mkdirs()
        val sentences = JSONArray()
        timeline.sentences.forEach { sentences.put(JSONArray().put(it.sentenceId).put(it.startMs).put(it.endMs)) }
        val body = JSONObject().put("mode", timeline.mode.name).put("fileSpeedPercent", timeline.fileSpeedPercent).put("durationMs", timeline.durationMs).put("sentences", sentences)
        file(documentId).writeText(body.put("cleanerVersion", cleanerVersion).toString())
        kept[documentId] = Kept(timeline, cleanerVersion)
    }

    fun delete(documentId: String) {
        kept -= documentId
        file(documentId).delete()
    }

    private fun file(documentId: String) = File(folder, "$documentId.json")

    private fun fromFile(documentId: String): Kept? = runCatching {
        val body = JSONObject(file(documentId).readText())
        val array = body.getJSONArray("sentences")
        val sentences = (0 until array.length()).map { index ->
            val entry = array.getJSONArray(index)
            TimedSentence(entry.getInt(0), entry.getLong(1), entry.getLong(2))
        }
        val timeline = AudiobookTimeline(AudiobookMode.valueOf(body.getString("mode")), body.getInt("fileSpeedPercent"), body.getLong("durationMs"), sentences)
        // Version 0.2 didn't write it.
        Kept(timeline, if (body.has("cleanerVersion")) body.getInt("cleanerVersion") else null)
    }.getOrNull()
}
