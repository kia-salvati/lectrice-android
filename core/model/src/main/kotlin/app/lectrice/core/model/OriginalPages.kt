package app.lectrice.core.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [Fit]: 1,440 pixels on the longer side, to read. [Zoom]: 2,400, to look closer. */
enum class PageSize { Fit, Zoom }

/** A PNG or JPEG file; [width] and [height] are its pixels. */
class PageImage(val width: Int, val height: Int, val bytes: ByteArray)

interface PageRepository {
    /**
     * PDF page [pageIndex] (from 1), drawn in the PDF worker's process and kept nowhere. It waits while another PDF is read.
     * Cancelling the coroutine ends the worker.
     */
    suspend fun page(documentId: String, pageIndex: Int, size: PageSize): PageImage
}

/** [image] can still be the page before, until the new one is there: [imageIndex] says which. */
data class PageView(
    val pageIndex: Int,
    val image: PageImage? = null,
    val imageIndex: Int? = null,
    /** [image] has all the pixels there are ([PageSize.Zoom]). */
    val isSharp: Boolean = false,
    val isLoading: Boolean = true,
    /** Loading takes long: most likely another PDF is being read, and the page comes after it. */
    val isSlow: Boolean = false,
    val error: ErrorName? = null,
)

/**
 * One book's pages for whoever looks at them, one at a time: asking for another page ends the one that is being drawn, and
 * [scope]'s end leaves nothing running. At most one picture is held, and the one it replaces until then.
 */
class PageLoader(private val pages: PageRepository, private val documentId: String, private val scope: CoroutineScope) {
    /** Not a data class: asking again after a failure is a new request. */
    private class Request(val pageIndex: Int, val size: PageSize)

    private val requests = MutableStateFlow<Request?>(null)
    private val state = MutableStateFlow<PageView?>(null)

    /** Null while nobody looks at a page. */
    val view: StateFlow<PageView?> = state.asStateFlow()

    init {
        scope.launch { requests.collectLatest { request -> if (request == null) state.value = null else load(request) } }
    }

    fun show(pageIndex: Int) {
        requests.value = Request(pageIndex, PageSize.Fit)
    }

    /** The shown page again with more pixels; the one that is there stays until then, also when this fails. */
    fun sharpen() {
        if (state.value?.isSharp != true) requests.update { shown -> shown?.let { Request(it.pageIndex, PageSize.Zoom) } }
    }

    /** Drops the picture, too. */
    fun close() {
        requests.value = null
    }

    private suspend fun load(request: Request) = coroutineScope {
        val sharpens = request.size == PageSize.Zoom && state.value?.imageIndex == request.pageIndex
        state.update { PageView(request.pageIndex, it?.image, it?.imageIndex, isSharp = false, isLoading = !sharpens) }
        val slow = launch {
            delay(SLOW_MS)
            state.update { it?.copy(isSlow = it.isLoading) }
        }
        try {
            val image = pages.page(documentId, request.pageIndex, request.size)
            state.value = PageView(request.pageIndex, image, request.pageIndex, isSharp = request.size == PageSize.Zoom, isLoading = false)
        } catch (error: LectriceError) {
            state.update { if (sharpens) it else PageView(request.pageIndex, isLoading = false, error = error.name) }
        } finally {
            slow.cancel()
        }
    }

    private companion object {
        const val SLOW_MS = 3_000L
    }
}
