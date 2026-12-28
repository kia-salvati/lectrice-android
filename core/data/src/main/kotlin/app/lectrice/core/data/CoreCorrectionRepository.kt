package app.lectrice.core.data

import app.lectrice.core.model.Correction
import app.lectrice.core.model.CorrectionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class CoreCorrectionRepository(private val core: RustCore) : CorrectionRepository {
    private val changesMade = MutableStateFlow(0L)
    override val changes: StateFlow<Long> = changesMade.asStateFlow()

    override suspend fun corrections(): List<Correction> = core.call("list_corrections") { it.listCorrections().map(Mappers::correction) }

    /** What is switched off is in a backup, too. The core goes on when the caller is cancelled. */
    override suspend fun switch(id: String, isOn: Boolean): Correction = try {
        core.change("switch_correction") { Mappers.correction(it.switchCorrection(id, isOn)) }
    } finally {
        changed()
    }

    override fun onRestored() = changed()

    private fun changed() = changesMade.update { it + 1 }
}
