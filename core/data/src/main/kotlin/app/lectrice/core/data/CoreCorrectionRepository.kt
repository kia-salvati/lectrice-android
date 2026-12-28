package app.lectrice.core.data

import app.lectrice.core.model.Correction
import app.lectrice.core.model.CorrectionRepository

class CoreCorrectionRepository(private val core: RustCore) : CorrectionRepository {
    override suspend fun corrections(): List<Correction> = core.call("list_corrections") { it.listCorrections().map(Mappers::correction) }

    /** What is switched off is in a backup, too. */
    override suspend fun switch(id: String, isOn: Boolean): Correction = core.change("switch_correction") { Mappers.correction(it.switchCorrection(id, isOn)) }
}
