package app.lectrice.core.data

import uniffi.lectrice_ffi.EngineConfig
import uniffi.lectrice_ffi.EngineStatus

/** The core's one speech engine. Both calls block. */
interface CoreEngine {
    fun reload(config: EngineConfig): EngineStatus

    fun unload()
}

class RustEngine(private val core: RustCore) : CoreEngine {
    override fun reload(config: EngineConfig): EngineStatus = core.blocking("reload_engine") { it.reloadEngine(config) }

    override fun unload() = core.blocking("unload_engine") { it.unloadEngine() }
}
