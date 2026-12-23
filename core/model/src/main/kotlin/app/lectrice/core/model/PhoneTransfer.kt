package app.lectrice.core.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one file that Android may carry from phone to phone: a backup like those made by hand. Every call may throw [LectriceError]. */
interface TransferRepository {
    /** Another phone's file is here and wasn't dealt with yet. Always false once [settle] or [write] was called on this phone. */
    val hasArrived: Boolean

    /** Goes up whenever what a backup holds can have changed. */
    val changes: StateFlow<Long>

    /** Joins the arrived file with the library, as untrusted as any backup, and returns its settings. After a few tries [hasArrived] ends. */
    suspend fun restore(): BackupSettings?

    /** From now on the file is this phone's own. */
    suspend fun settle()

    /** Replaces the file as a whole, or leaves it as it was. */
    suspend fun write(settings: BackupSettings)
}

/**
 * "New phone" (spec §14). On the first start the file of the old phone is restored, once, and never into a library in use. After that
 * this phone's own file is written anew while nobody reads or listens, and only when something changed.
 */
class PhoneTransfer(
    private val files: TransferRepository,
    private val library: LibraryRepository,
    private val settings: SettingsStore,
    playback: Flow<PlaybackStatus>,
    private val scope: CoroutineScope,
) {
    private val ready = MutableStateFlow(!files.hasArrived)
    /** False only while the old phone's file is restored: the library and the settings would change under the reader. */
    val isReady: StateFlow<Boolean> = ready.asStateFlow()

    private val inForeground = MutableStateFlow(false)
    private val isIdle: Flow<Boolean> = combine(inForeground, playback) { isShown, status -> !isShown && status !in LISTENING }

    fun start() {
        scope.launch {
            try {
                takeOver()
            } catch (error: LectriceError) {
                // Logged by the repository. The file stays for the next start.
            } finally {
                ready.value = true
            }
            keepWritten()
        }
    }

    fun onForeground() {
        inForeground.value = true
    }

    fun onBackground() {
        inForeground.value = false
    }

    private suspend fun takeOver() {
        if (files.hasArrived && !isInUse()) {
            try {
                files.restore()?.let { restored -> settings.update(restored::applyTo) }
            } catch (error: LectriceError) {
                if (error.name != ErrorName.BackupInvalid) throw error
            }
        }
        files.settle()
    }

    private suspend fun isInUse(): Boolean = library.listRecent(1, 0).total > 0 || library.countWaiting() > 0 || library.listDamaged().isNotEmpty()

    private suspend fun keepWritten() {
        var written: Pair<Long, BackupSettings>? = null
        combine(files.changes, settings.settings.map(BackupSettings::of), isIdle) { changes, kept, isIdle -> (changes to kept).takeIf { isIdle } }
            .distinctUntilChanged()
            .collectLatest { current ->
                if (current == null || current == written) return@collectLatest
                delay(QUIET_MS)
                // Coming back to the app doesn't end what has begun.
                withContext(NonCancellable) { if (write(current.second)) written = current }
            }
    }

    private suspend fun write(kept: BackupSettings): Boolean = try {
        // One that couldn't be restored yet gets another try, as long as nothing here takes its place.
        val isKept = files.hasArrived && !isInUse()
        if (!isKept) files.write(kept)
        !isKept
    } catch (error: LectriceError) {
        // Logged by the repository. The next change tries again.
        false
    }

    private companion object {
        val LISTENING = setOf(PlaybackStatus.Preparing, PlaybackStatus.Playing, PlaybackStatus.CatchingUp)
        /** The last place and the books removed are saved in this time. */
        const val QUIET_MS = 1_000L
    }
}
