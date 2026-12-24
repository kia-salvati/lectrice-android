package app.lectrice.core.model

/** Port of `frontend/src/utils/listItems.ts`. */
object ListItems {
    /** The core strips drawn bullets but keeps printed numbers and letters: `NUMBERED_ITEM` in its `line_kinds.rs`. */
    private val OWN_MARKER = Regex("""^(\d{1,2}([.)]\s+|\s[-–]\s)|\([a-z0-9]{1,2}\)\s|[a-z][.)]\s)""")

    /** "1. …", "2) …", "(a) …": the item shows its own number, so it gets no bullet. */
    fun hasOwnMarker(text: String): Boolean = OWN_MARKER.containsMatchIn(text)
}
