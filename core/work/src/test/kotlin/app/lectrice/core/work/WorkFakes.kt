package app.lectrice.core.work

import app.lectrice.core.data.ModelSpec
import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.PauseReason
import app.lectrice.core.model.PlaybackSpeed
import java.lang.reflect.Proxy

internal fun pausedExport(id: String, pausedBy: PauseReason, error: ErrorName? = null) = AudioExport(
    id = id, documentId = "book", voiceId = "af_heart", speed = PlaybackSpeed.X1, engineId = ModelSpec.Fast.info.engineId, range = null, rangeLabel = null,
    title = "Invented", status = ExportStatus.Paused, pausedBy = pausedBy, assembling = false, error = error, sentencesDone = 42, sentencesTotal = 100,
    partsDone = 0, partsTotal = 3, secondsLeft = null, fileBytes = null, filePath = null, sharedUri = null,
    waitingForEngine = false, waitingForOtherSpeech = false,
)

/** For the members a test never reaches. */
internal inline fun <reified T : Any> notUsed(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T
