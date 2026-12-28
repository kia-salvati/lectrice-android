package app.lectrice.feature.settings

import androidx.lifecycle.ViewModel
import app.lectrice.core.model.Correction
import app.lectrice.core.model.CorrectionRepository
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The list "Words from Lectrice". */
data class LectriceWordsState(
    /** Null until it has come once. The switches stand as they were pressed last. */
    val entries: List<Correction>? = null,
    /** It couldn't be read. One that was read before is still there. */
    val hasFailed: Boolean = false,
    val refusal: Refusal? = null,
) {
    /** The switch of this entry went back. */
    data class Refusal(val id: String, val name: ErrorName)
}

interface LectriceWordsActions {
    fun load()

    /** It shows at once, and goes back if it can't be kept ([LectriceWordsState.refusal]). */
    fun switch(id: String, isOn: Boolean)
}

/**
 * One for the whole app, in its [work] scope on the main thread: what was pressed is also done when the page is left at once. The core is asked
 * one thing after the other, so a list that comes is never older than a switch.
 */
class LectriceWords(private val corrections: CorrectionRepository, private val work: CoroutineScope) : LectriceWordsActions {
    private val mutable = MutableStateFlow(LectriceWordsState())
    val state: StateFlow<LectriceWordsState> = mutable.asStateFlow()

    private val oneAtATime = Mutex()

    /** As the core has them. */
    private var kept: List<Correction> = emptyList()

    /** What was pressed, by the ids, until the core has answered. */
    private val pressed = mutableMapOf<String, Boolean>()

    init {
        // A restored backup can have switched some.
        work.launch { corrections.changes.drop(1).collect { if (mutable.value.entries != null) load() } }
    }

    override fun load() {
        mutable.update { it.copy(hasFailed = false) }
        work.launch { oneAtATime.withLock { read() } }
    }

    private suspend fun read() = try {
        kept = corrections.corrections()
        show()
    } catch (_: LectriceError) {
        mutable.update { it.copy(hasFailed = true) }
    }

    private fun show() = mutable.update { state -> state.copy(entries = kept.map { it.copy(isOn = pressed[it.id] ?: it.isOn) }) }

    override fun switch(id: String, isOn: Boolean) {
        pressed[id] = isOn
        forgetRefusal()
        show()
        work.launch { oneAtATime.withLock { send(id) } }
    }

    private suspend fun send(id: String) {
        // The turn of an earlier press can have done this one, too.
        val isOn = pressed[id] ?: return
        val refusal = if (kept.any { it.id == id && it.isOn == isOn }) null else ask(id, isOn)
        // It was pressed again meanwhile: that press has a turn of its own.
        if (pressed[id] != isOn) return
        pressed -= id
        show()
        if (refusal != null) mutable.update { it.copy(refusal = refusal) }
    }

    private suspend fun ask(id: String, isOn: Boolean): LectriceWordsState.Refusal? = try {
        val switched = corrections.switch(id, isOn)
        kept = kept.map { if (it.id == id) switched else it }
        null
    } catch (error: LectriceError) {
        LectriceWordsState.Refusal(id, error.name)
    }

    /** The page is left. */
    fun forgetRefusal() = mutable.update { it.copy(refusal = null) }
}

/** The page, for as long as it is open. */
class WordsViewModel(private val words: LectriceWords) : ViewModel(), LectriceWordsActions by words {
    val uiState: StateFlow<LectriceWordsState> = words.state

    init {
        words.load()
    }

    override fun onCleared() = words.forgetRefusal()
}
