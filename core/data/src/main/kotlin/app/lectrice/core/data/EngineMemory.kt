package app.lectrice.core.data

/**
 * Whether the phone has the memory for a voice engine. Without it Android ends the app while the engine loads, or
 * sherpa-onnx aborts; neither can be caught. The numbers were measured on the desktop (2026-12-20): the peak while
 * speaking a 10 s sentence, and what an idle engine holds. There is no margin on top: Android closes cached apps before it
 * touches the one in front.
 */
object EngineMemory {
    private const val MB = 1_000_000L

    /** [availableBytes] null: unknown, which counts as enough. [loaded] goes before [wanted] comes. */
    fun fits(availableBytes: Long?, wanted: ModelSpec, loaded: ModelSpec?): Boolean =
        availableBytes == null || availableBytes + (loaded?.let(::heldBytes) ?: 0) >= neededBytes(wanted)

    private fun neededBytes(spec: ModelSpec): Long = if (spec == ModelSpec.Full) 640 * MB else 490 * MB

    private fun heldBytes(spec: ModelSpec): Long = if (spec == ModelSpec.Full) 400 * MB else 240 * MB
}
