package app.lectrice.core.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Two invented entries, one of each kind, both on. */
class FakeCorrections : CorrectionRepository {
    var entries = listOf(
        Correction("tides", CorrectionKind.Rule, "Tides", "The number of a tide is read as a word.", listOf(CorrectionExample("Tide 2", "Tide Two"), CorrectionExample("Tide 3", "Tide Three")), isOn = true),
        Correction("harbour", CorrectionKind.Word, "Harbour", "The short form is read as the whole word.", listOf(CorrectionExample("hbr.", "harbour")), isOn = true),
    )

    /** Every call fails with it. */
    var failure: ErrorName? = null

    /** Set: a switch waits for it. */
    var answers: CompletableDeferred<Unit>? = null

    /** Set: a list that is asked for waits for it, and is as old as the question then. */
    var listAnswers: CompletableDeferred<Unit>? = null

    override val changes = MutableStateFlow(0L)

    override suspend fun corrections(): List<Correction> {
        failure?.let { throw LectriceError(it) }
        return entries.also { listAnswers?.await() }
    }

    /** What was asked for, also if it failed. */
    val asked = mutableListOf<Pair<String, Boolean>>()

    /** Another number also after one that failed, as the real one. */
    override suspend fun switch(id: String, isOn: Boolean): Correction = try {
        asked += id to isOn
        answers?.await()
        failure?.let { throw LectriceError(it) }
        val switched = entries.firstOrNull { it.id == id }?.copy(isOn = isOn) ?: throw LectriceError(ErrorName.CorrectionNotFound)
        entries = entries.map { if (it.id == id) switched else it }
        switched
    } finally {
        changes.update { it + 1 }
    }

    override fun onRestored() = changes.update { it + 1 }
}
