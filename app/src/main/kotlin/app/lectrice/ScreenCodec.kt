package app.lectrice

/**
 * The back stack as strings for the Activity's saved state, so the same screens are there again after the app's process was ended. Entries that no
 * longer parse are dropped.
 */
object ScreenCodec {
    private const val SEPARATOR = ':'
    private const val READER = "Reader"
    private const val STORAGE = "Storage"
    private const val EXPORT = "Export"

    fun encode(stack: List<Screen>): ArrayList<String> = stack.mapTo(ArrayList()) { screen ->
        when (screen) {
            is Screen.Reader -> "$READER$SEPARATOR${screen.documentId}"
            is Screen.Storage -> "$STORAGE$SEPARATOR${screen.requestedBytes ?: ""}"
            is Screen.Export -> "$EXPORT$SEPARATOR${screen.documentId}"
            else -> simple.entries.first { it.value == screen }.key
        }
    }

    fun decode(saved: List<String>): List<Screen> = saved.mapNotNull { entry ->
        val name = entry.substringBefore(SEPARATOR)
        val argument = entry.substringAfter(SEPARATOR, "")
        when (name) {
            READER -> argument.takeIf { it.isNotEmpty() }?.let(Screen::Reader)
            STORAGE -> Screen.Storage(argument.toLongOrNull())
            EXPORT -> argument.takeIf { it.isNotEmpty() }?.let(Screen::Export)
            else -> simple[name]
        }
    }.withOneReader()

    /** Version 0.2 could have several. The upper one was seen last, and takes the place of the first, as in [Navigator.showBook]. */
    private fun List<Screen>.withOneReader(): List<Screen> {
        val first = indexOfFirst { it is Screen.Reader }
        return if (first < 0) this else take(first) + drop(indexOfLast { it is Screen.Reader })
    }

    private val simple: Map<String, Screen> = listOf(
        Screen.Library, Screen.Settings, Screen.Words, Screen.Welcome, Screen.ChooseModel, Screen.Download, Screen.ModelPage, Screen.Licenses, Screen.ComputerHelper,
    ).associateBy { it.toString() }
}
