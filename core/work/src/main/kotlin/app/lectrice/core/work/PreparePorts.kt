package app.lectrice.core.work

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import app.lectrice.core.data.Log
import app.lectrice.core.data.RustCore
import app.lectrice.core.data.toRecord
import app.lectrice.core.model.PrepareRequest
import app.lectrice.core.model.ReadAloud
import app.lectrice.core.model.suspendRunCatching
import org.json.JSONObject
import uniffi.lectrice_ffi.PrepareStatusRecord

/** How far a range is, in sentences. [total] is 0 when the core has no job for the book. */
data class PrepareProgress(val ready: Int, val total: Int, val running: Boolean) {
    val done: Boolean get() = total > 0 && ready >= total
}

/** The core's prepare jobs. Null: the core can't say or start it, e.g. without an engine. */
interface PrepareJobs {
    suspend fun status(documentId: String): PrepareProgress?

    suspend fun isOnHelper(documentId: String): Boolean

    suspend fun start(request: PrepareRequest, onHelper: Boolean): PrepareProgress?

    suspend fun stop(documentId: String)

    /** Stops the job and lifts the pin. */
    suspend fun cancel(documentId: String)
}

/** The ranges that were asked for, per document id. They outlive the process; the core's jobs don't. */
interface PrepareStore {
    fun load(): Map<String, PrepareRequest>

    fun save(requests: Map<String, PrepareRequest>)
}

class CorePrepareJobs(private val core: RustCore) : PrepareJobs {
    override suspend fun status(documentId: String) = suspendRunCatching { core.call("prepare_status") { it.prepareStatus(documentId) } }.getOrNull()?.toProgress()

    override suspend fun isOnHelper(documentId: String) = suspendRunCatching { core.call("prepare_on_helper") { it.prepareOnHelper(documentId) } }.getOrDefault(false)

    override suspend fun start(request: PrepareRequest, onHelper: Boolean): PrepareProgress? {
        val (from, to) = request.fromSentence.toUInt() to request.toSentence.toUInt()
        return suspendRunCatching {
            if (onHelper) {
                core.call("start_prepare_on_helper") { it.startPrepareOnHelper(request.documentId, request.voiceId, request.readAloud.toRecord(), from, to) }
            } else {
                core.call("start_prepare") { it.startPrepare(request.documentId, request.voiceId, request.readAloud.toRecord(), from, to) }
            }
        }.onFailure { Log.w(SCOPE, "prepare couldn't start", it) }.getOrNull()?.toProgress()
    }

    override suspend fun stop(documentId: String) {
        suspendRunCatching { core.call("stop_prepare") { it.stopPrepare(documentId) } }
    }

    override suspend fun cancel(documentId: String) {
        suspendRunCatching { core.call("cancel_prepare") { it.cancelPrepare(documentId) } }
    }

    private fun PrepareStatusRecord.toProgress() = PrepareProgress(ready.toInt(), total.toInt(), running)

    private companion object {
        const val SCOPE = "Prepare"
    }
}

class PreferencesPrepareStore(context: Context) : PrepareStore {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): Map<String, PrepareRequest> = prefs.all.mapNotNull { (key, value) ->
        suspendRunCatching {
            val json = JSONObject(value as String)
            key to PrepareRequest(
                documentId = key,
                voiceId = json.getString("voice"),
                // A range asked for by an older version says nothing about footnotes.
                readAloud = ReadAloud(skippedBlocks = json.getBoolean("readSkipped"), footnotes = json.optBoolean("readFootnotes")),
                fromSentence = json.getInt("from"),
                toSentence = json.getInt("to"),
                upToLabel = json.getString("upTo"),
                createdAtEpochMs = json.getLong("created"),
            )
        }.getOrNull()
    }.toMap()

    override fun save(requests: Map<String, PrepareRequest>) {
        val editor = prefs.edit().clear()
        requests.forEach { (id, request) ->
            val json = JSONObject()
                .put("voice", request.voiceId)
                .put("readSkipped", request.readAloud.skippedBlocks)
                .put("readFootnotes", request.readAloud.footnotes)
                .put("from", request.fromSentence)
                .put("to", request.toSentence)
                .put("upTo", request.upToLabel)
                .put("created", request.createdAtEpochMs)
            editor.putString(id, json.toString())
        }
        editor.apply()
    }

    private companion object {
        const val FILE = "prepare"
    }
}

/** Plugged in and not low (file 14 §3). */
class Charger(private val context: Context) {
    fun isCharging(): Boolean {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * PERCENT / battery.getIntExtra(BatteryManager.EXTRA_SCALE, PERCENT).coerceAtLeast(1)
        return plugged && level > LOW_PERCENT
    }

    private companion object {
        const val PERCENT = 100
        const val LOW_PERCENT = 15
    }
}
