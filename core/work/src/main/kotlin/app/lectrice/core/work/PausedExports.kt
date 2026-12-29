package app.lectrice.core.work

import app.lectrice.core.data.Log
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.WhyPaused
import app.lectrice.core.model.suspendRunCatching
import app.lectrice.core.model.whyPaused
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Something that a paused export may have waited for. */
internal enum class Chance { AppInFront, Voice, PhoneIsCalm }

/**
 * Which paused exports go on by themselves, and when. Never one that its user paused, that the voice couldn't read, or that has no room: they
 * wait for him.
 *
 * A voice can work for a moment and fail again, and each try costs a load of the model and the unfinished part. So an export that waits for its
 * voice is tried [VOICE_TRIES] times without a new part, and then only when the app comes to the front.
 */
internal class PausedExports(
    private val exports: ExportRepository,
    /** Neither heat nor battery holds it up now. */
    private val mayRun: (exportId: String) -> Boolean,
    /** Starts it if need be. Without the service nobody looks after heat and battery while an export is made. */
    private val isServiceThere: () -> Boolean,
    /** Its voice model is installed. */
    private val hasModel: (AudioExport) -> Boolean,
    private val goOn: suspend (exportId: String) -> Unit,
) {
    private val oneAtATime = Mutex()
    private val tries = mutableMapOf<String, Tries>()

    /** The service is there before the first of them goes on. */
    val isUnderWay: Boolean get() = oneAtATime.isLocked

    suspend fun goOnAfter(chance: Chance) = oneAtATime.withLock {
        suspendRunCatching { exports.refresh() }
        val all = exports.exports.value
        if (chance == Chance.AppInFront) tries.clear()
        tries.keys.retainAll(all.filter { it.isUnfinished }.mapTo(mutableSetOf()) { it.id })
        val silent = mutableSetOf<String>()
        for (export in all.sortedBy { it.id }) {
            val why = export.whyPaused(exports.systemPauseCause.value[export.id]) ?: continue
            if (export.engineId in silent || !mayEnd(export, why, chance)) continue
            // Without its model it is no try: it goes on when that is installed again.
            if (why == WhyPaused.NoVoice && (!hasModel(export) || isGivenUp(export))) continue
            if (!isServiceThere()) break
            Log.i(SCOPE, "export goes on id=${export.id} why=$why chance=$chance")
            // The others with this voice can't go on either.
            if (suspendRunCatching { goOn(export.id) }.isFailure) silent += export.engineId
        }
    }

    private fun mayEnd(export: AudioExport, why: WhyPaused, chance: Chance): Boolean = when (why) {
        WhyPaused.ByHand, WhyPaused.Unreadable, WhyPaused.StorageFull -> false
        WhyPaused.NoVoice -> chance != Chance.PhoneIsCalm
        WhyPaused.Heat, WhyPaused.Battery -> chance != Chance.Voice && mayRun(export.id)
        WhyPaused.System -> chance == Chance.AppInFront
    }

    private fun isGivenUp(export: AudioExport): Boolean {
        val soFar = tries.getOrPut(export.id) { Tries(VOICE_TRIES) }
        soFar.saw(export.partsDone)
        return soFar.isOver()
    }

    companion object {
        private const val SCOPE = "Exports"
        const val VOICE_TRIES = 3
    }
}
