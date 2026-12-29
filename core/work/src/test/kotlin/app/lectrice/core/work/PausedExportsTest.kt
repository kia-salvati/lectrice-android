package app.lectrice.core.work

import app.lectrice.core.model.AudioExport
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.ExportRepository
import app.lectrice.core.model.ExportStatus
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.PauseReason
import app.lectrice.core.model.SystemPauseCause
import app.lectrice.core.work.PausedExports.Companion.VOICE_TRIES
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** What goes on by itself, when, and how often. */
class PausedExportsTest {
    private val list = MutableStateFlow<List<AudioExport>>(emptyList())
    private val causes = MutableStateFlow<Map<String, SystemPauseCause>>(emptyMap())
    private val wentOn = mutableListOf<String>()
    private var isVoiceThere = true
    private var isPhoneCalm = true
    /** Their user has continued them on a low battery. */
    private var continued = emptySet<String>()
    private var isServiceThere = true
    private var deletedModels = emptySet<String>()
    private val paused = PausedExports(
        object : ExportRepository by notUsed() {
            override val exports = list
            override val systemPauseCause = causes
            override suspend fun refresh() = Unit
        },
        { isPhoneCalm || it in continued },
        { isServiceThere },
        { it.engineId !in deletedModels },
    ) { id ->
        wentOn += id
        if (!isVoiceThere) throw LectriceError(ErrorName.SpeechEngineUnavailable)
        change(id) { it.copy(status = ExportStatus.Running, pausedBy = null, error = null) }
    }

    private fun change(id: String, by: (AudioExport) -> AudioExport) = list.update { all -> all.map { if (it.id == id) by(it) else it } }

    private fun voiceFails(id: String, partsDone: Int = 0) =
        change(id) { it.copy(status = ExportStatus.Paused, pausedBy = PauseReason.EngineSwitch, error = ErrorName.SpeechEngineUnavailable, partsDone = partsDone) }

    private suspend fun after(chance: Chance): List<String> {
        wentOn.clear()
        paused.goOnAfter(chance)
        return wentOn.toList()
    }

    /** All that an export can be paused for, one of each. */
    private fun oneOfEach() {
        list.value = listOf(
            pausedExport("by hand", PauseReason.User),
            pausedExport("by hand while the voice was gone", PauseReason.User, ErrorName.SpeechEngineUnavailable),
            pausedExport("unreadable", PauseReason.User, ErrorName.SpeechSynthesisFailed),
            pausedExport("no room", PauseReason.StorageFull, ErrorName.StorageFull),
            pausedExport("voice gone", PauseReason.EngineSwitch, ErrorName.SpeechEngineUnavailable),
            pausedExport("closed", PauseReason.System),
            pausedExport("time limit", PauseReason.System),
            pausedExport("heat", PauseReason.System),
            pausedExport("battery", PauseReason.System),
            pausedExport("not loaded", PauseReason.System),
            pausedExport("done", PauseReason.System).copy(status = ExportStatus.Done, pausedBy = null),
        )
        causes.value = mapOf("time limit" to SystemPauseCause.TimeLimit, "heat" to SystemPauseCause.Heat, "battery" to SystemPauseCause.Battery, "not loaded" to SystemPauseCause.NoVoice)
    }

    @Test
    fun `each chance is one for those that waited for it, and none for a pause by hand`() = runTest {
        oneOfEach()
        assertEquals(listOf("battery", "closed", "heat", "not loaded", "time limit", "voice gone"), after(Chance.AppInFront))
        oneOfEach()
        assertEquals(listOf("not loaded", "voice gone"), after(Chance.Voice))
        oneOfEach()
        assertEquals(listOf("battery", "heat"), after(Chance.PhoneIsCalm))
    }

    @Test
    fun `opening the app cools no phone and charges none`() = runTest {
        isPhoneCalm = false
        oneOfEach()
        assertEquals(listOf("closed", "not loaded", "time limit", "voice gone"), after(Chance.AppInFront))
    }

    @Test
    fun `one that may use the battery goes on when the phone has cooled down, though it still saves battery`() = runTest {
        isPhoneCalm = false
        continued = setOf("heat")
        oneOfEach()
        assertEquals(listOf("heat"), after(Chance.PhoneIsCalm))
    }

    @Test
    fun `none goes on without the service`() = runTest {
        isServiceThere = false
        oneOfEach()
        for (chance in Chance.entries) assertEquals("$chance", emptyList<String>(), after(chance))
    }

    /** Two exports with two models, of which one fails: whenever the other is loaded, there is a voice again. */
    @Test
    fun `a voice that fails each time is tried only so often, until the app is opened`() = runTest {
        list.value = listOf(pausedExport("a", PauseReason.EngineSwitch, ErrorName.SpeechEngineUnavailable))
        suspend fun triesOf(chances: Int) = (1..chances).sumOf { after(Chance.Voice).size.also { voiceFails("a") } }
        assertEquals(VOICE_TRIES, triesOf(100))

        assertEquals(listOf("a"), after(Chance.AppInFront))
        voiceFails("a")
        assertEquals("and counted anew from there", VOICE_TRIES - 1, triesOf(100))
    }

    @Test
    fun `an export that gets a part further each time goes on as often as it takes`() = runTest {
        list.value = listOf(pausedExport("a", PauseReason.EngineSwitch, ErrorName.SpeechEngineUnavailable))
        for (part in 1..50) {
            assertEquals("part $part", listOf("a"), after(Chance.Voice))
            voiceFails("a", partsDone = part)
        }
    }

    @Test
    fun `one that is given up holds up no other`() = runTest {
        list.value = listOf(pausedExport("a", PauseReason.EngineSwitch, ErrorName.SpeechEngineUnavailable))
        repeat(VOICE_TRIES) { after(Chance.Voice); voiceFails("a") }
        list.update { it + pausedExport("b", PauseReason.EngineSwitch, ErrorName.SpeechEngineUnavailable) }
        assertEquals(listOf("b"), after(Chance.Voice))
    }

    @Test
    fun `without a voice one try is enough for all that need it`() = runTest {
        oneOfEach()
        isVoiceThere = false
        assertEquals(1, after(Chance.AppInFront).size)

        list.value = listOf("a" to "one", "b" to "one", "c" to "two").map { (id, model) -> pausedExport(id, PauseReason.System).copy(engineId = model) }
        assertEquals("another model may work", listOf("a", "c"), after(Chance.AppInFront))
    }

    /** Each voice that is loaded for the reading would use up one of its tries, and tell him again that it is paused. */
    @Test
    fun `one whose model was deleted isn't tried before it is installed again`() = runTest {
        list.value = listOf(pausedExport("a", PauseReason.System).copy(engineId = "deleted"))
        causes.value = mapOf("a" to SystemPauseCause.NoVoice)
        deletedModels = setOf("deleted")
        for (chance in List(VOICE_TRIES + 1) { Chance.Voice } + Chance.AppInFront) assertEquals("$chance", emptyList<String>(), after(chance))
        deletedModels = emptySet()
        assertEquals(listOf("a"), after(Chance.Voice))
    }
}
