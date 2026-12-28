package app.lectrice.core.model

/** How long it is quiet between sentences, paragraphs and titles. [id]: its name in a backup, which the computer writes and reads, too. */
enum class PauseStyle(val id: String) {
    /** As in version 0.2. */
    Short("short"),
    Natural("natural"),
    Long("long");

    companion object {
        fun byId(id: String?): PauseStyle? = entries.firstOrNull { it.id == id }
    }
}
