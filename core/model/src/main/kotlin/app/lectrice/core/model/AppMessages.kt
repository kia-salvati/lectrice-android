package app.lectrice.core.model

/** What the app says on any screen, for some seconds. */
sealed interface AppMessage {
    /** The book that gave way to another one; there is a way back to it. */
    data class Waits(val documentId: String, val title: String, val pageLabel: String) : AppMessage

    /** PDFs that were added and don't open by themselves. */
    sealed interface Import : AppMessage

    /** Its button opens the book. */
    sealed interface OneImport : Import {
        val documentId: String
    }

    data class Added(override val documentId: String, val fileName: String) : OneImport

    data class AlreadyThere(override val documentId: String) : OneImport

    data class SeveralAdded(val count: Int) : Import

    /** Something to know, and nothing to press. */
    sealed interface Plain : AppMessage

    data object SentenceLeftOut : Plain

    data object ComputerLost : Plain

    /** A PDF. The library keeps the reason. */
    data object NotAdded : Plain

    data class PlaceNotSaved(val isStorageFull: Boolean) : Plain

    /** The sleep timer waited for the end of a chapter, and this book has none. */
    data object NoChapters : Plain

    data class NotOpened(val title: String) : Plain

    /** A voice model that was just chosen; [used], the one before, is the chosen one again. */
    data class ModelNotLoaded(val wanted: String, val used: String, val lowMemory: Boolean) : Plain
}

/** How long it is seen. */
val AppMessage.shownMs: Long get() = when (this) {
    is AppMessage.Waits -> 10_000
    is AppMessage.Import -> 8_000
    is AppMessage.Plain -> 4_000
}

/** After how long out of sight nobody needs it any more; null: never. */
private val AppMessage.outdatedMs: Long? get() = when (this) {
    is AppMessage.Waits -> 2 * 60_000L
    is AppMessage.Import, is AppMessage.PlaceNotSaved, is AppMessage.ModelNotLoaded -> null
    is AppMessage.Plain -> 60_000
}

/** The first one goes first. Messages of the same kind don't stand in line: the newest takes the place. */
private enum class MessageKind {
    Waits, Import,

    /** Kinds of their own, so that no other plain one takes their place before they were seen. */
    PlaceNotSaved, ModelNotLoaded,
    Plain,
}

private val AppMessage.kind: MessageKind get() = when (this) {
    is AppMessage.Waits -> MessageKind.Waits
    is AppMessage.Import -> MessageKind.Import
    is AppMessage.PlaceNotSaved -> MessageKind.PlaceNotSaved
    is AppMessage.ModelNotLoaded -> MessageKind.ModelNotLoaded
    is AppMessage.Plain -> MessageKind.Plain
}

/**
 * Which message is seen: one at a time, and its time runs only while somebody can see it. A higher one comes at once; the lower one
 * waits and has its remaining time afterwards. A message that a screen draws itself goes before all of them: it answers what somebody has just done,
 * and the time to undo that runs.
 *
 * It has no timer: after every call its owner looks at [seen] and calls [look] again after [lookAgainInMs]. Not thread-safe.
 */
class AppMessages(private val elapsedMs: () -> Long) {
    private class Pending(var message: AppMessage, var unseenSinceMs: Long) {
        var leftMs = message.shownMs
    }

    private val pending = sortedMapOf<MessageKind, Pending>()
    private var shown: Pending? = null
    private var isInSight = false
    private var isHeld = false
    private var hasScreenOwn = false
    private var lookedAtMs = elapsedMs()

    /** Null also while nobody can see it. */
    val seen: AppMessage? get() = shown?.message

    /** The book that waits for "Go back", seen or not. When it goes here, the player may forget it. */
    val waits: AppMessage.Waits? get() = pending[MessageKind.Waits]?.message as AppMessage.Waits?

    /** From the last call on; null: nothing changes by itself. */
    val lookAgainInMs: Long? get() = pending.values.mapNotNull { if (it === shown) it.leftMs.takeUnless { isHeld } else it.outdatedInMs() }.minOrNull()

    /** Time has passed. */
    fun look() = change {}

    fun post(message: AppMessage) = change {
        val before = pending[message.kind]?.message
        // Its book has another name now.
        if (message is AppMessage.Waits && before is AppMessage.Waits && before.documentId == message.documentId) {
            pending.getValue(message.kind).message = message
        } else {
            pending[message.kind] = Pending(message.countedWith(before), lookedAtMs)
        }
    }

    /** The book that waited is heard again, or it is gone. */
    fun nobodyWaits() = change { pending -= MessageKind.Waits }

    /** The book was removed, so there is nothing to open any more. */
    fun bookIsGone(documentId: String) = change { if ((pending[MessageKind.Import]?.message as? AppMessage.OneImport)?.documentId == documentId) pending -= MessageKind.Import }

    /** Places are saved again. However late it is told, it has to be true. */
    fun placeIsSaved() = change { pending -= MessageKind.PlaceNotSaved }

    /** The button of the message was pressed. */
    fun pressed() = change { shown?.let { pending -= it.message.kind } }

    /** The app is in front, not over the lock screen, and nothing covers the place of the messages. */
    fun inSight(isInSight: Boolean) = change { this.isInSight = isInSight }

    /** A finger or the focus is on the message. */
    fun hold(isHeld: Boolean) = change { this.isHeld = isHeld }

    /** The screen has a message of its own and draws it. */
    fun screenHasOwn(hasOwn: Boolean) = change { hasScreenOwn = hasOwn }

    private fun change(what: () -> Unit) {
        val now = elapsedMs()
        shown?.let {
            if (!isHeld) it.leftMs -= now - lookedAtMs
            it.unseenSinceMs = now
        }
        lookedAtMs = now
        pending.values.removeAll { if (it === shown) it.leftMs <= 0 else (it.outdatedInMs() ?: 1L) <= 0 }
        what()
        shown = pending.values.firstOrNull()?.takeIf { isInSight && !hasScreenOwn }
    }

    private fun Pending.outdatedInMs(): Long? = message.outdatedMs?.let { it - (lookedAtMs - unseenSinceMs) }

    /** "2 PDFs were added". A PDF that was there already isn't added, and says less than several that are. */
    private fun AppMessage.countedWith(before: AppMessage?): AppMessage = when {
        this is AppMessage.Added && before is AppMessage.Added -> AppMessage.SeveralAdded(2)
        this is AppMessage.Added && before is AppMessage.SeveralAdded -> AppMessage.SeveralAdded(before.count + 1)
        this is AppMessage.AlreadyThere && before is AppMessage.SeveralAdded -> before
        else -> this
    }
}
