package app.lectrice.core.work

import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.PauseReason

/**
 * Those that are to be made, the next one first. What is being made keeps its model until it ends: pushed aside, it would lose the part that was
 * begun. Then come those of the loaded model, which the core takes without asking, then the oldest one.
 */
internal fun inTurn(exports: List<AudioExport>): List<AudioExport> =
    exports.filter { it.status == ExportStatus.Queued || it.status == ExportStatus.Running }
        .sortedWith(compareBy({ it.status != ExportStatus.Running }, { it.waitingForEngine }, { it.id }))

/**
 * The exports the core paused because the engine was rebuilt (a helper or model change): they ran at the last look
 * and are now paused "by the system" without a cause this app gave (heat, battery, time limit). They continue at once
 * instead of waiting for the app to come to the front, in the order they had ([ranBefore]): the core makes the one first that comes back first.
 */
internal fun pausedByEngineRebuild(ranBefore: List<String>, exports: List<AudioExport>, pausedForCause: Set<String>): List<String> {
    val paused = exports.filter { it.status == ExportStatus.Paused && it.pausedBy == PauseReason.System && it.id !in pausedForCause }.mapTo(mutableSetOf()) { it.id }
    return ranBefore.filter(paused::contains)
}
