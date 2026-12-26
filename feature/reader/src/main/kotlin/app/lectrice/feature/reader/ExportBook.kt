package app.lectrice.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectrice.core.model.Document
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.LectriceError
import app.lectrice.core.model.LibraryRepository
import app.lectrice.core.model.PlaybackController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExportBookState(
    val title: String? = null,
    /** Its text is made anew first, by a better cleaner. That can take a minute. */
    val isUpdating: Boolean = false,
    /** Null until it was read. */
    val document: Document? = null,
    val failure: ErrorName? = null,
)

/** The book of an export page that is a screen of its own: no reader has read it before. */
class ExportBook(private val documentId: String, private val library: LibraryRepository, private val playback: PlaybackController) : ViewModel() {
    private val state = MutableStateFlow(ExportBookState())
    val uiState: StateFlow<ExportBookState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                read()
            } catch (error: LectriceError) {
                state.update { it.copy(failure = error.name) }
            }
        }
    }

    private suspend fun read() {
        val overview = library.overview(documentId)
        state.update { it.copy(title = overview.summary.title, isUpdating = overview.isOutdated) }
        val document = library.getDocument(documentId, markOpened = false)
        // As in the reader: it can be the heard book, and page and player have to mean the same sentence by a number.
        if (overview.isOutdated) playback.readAgain(documentId)
        state.update { it.copy(isUpdating = false, document = document) }
    }
}
