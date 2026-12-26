package app.lectrice.feature.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.lectrice.core.designsystem.CoversScreen
import app.lectrice.core.designsystem.LectriceIconButton
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.Spinner
import app.lectrice.core.designsystem.Text
import app.lectrice.core.model.ErrorName
import app.lectrice.core.model.PageImage
import app.lectrice.core.model.PageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A decoded page; [pageIndex] says which, because the one before stays until the next is there. */
private class ShownPage(val bitmap: Bitmap, val pageIndex: Int)

/**
 * "F7 A": a page as the PDF shows it, over the whole reader. Turning pages here moves nothing in the book, and playback goes on.
 * The picture is let go of when the viewer closes or the app leaves the screen, and drawn again when it comes back.
 */
@Composable
internal fun PageViewer(pageIndex: Int, pageCount: Int, pageLabel: String, view: PageView?, actions: PageActions, onTurn: (pageIndex: Int) -> Unit, onClose: () -> Unit) {
    val c = LectriceTheme.colors
    LifecycleStartEffect(Unit) { onStopOrDispose { actions.closePage() } }
    LifecycleStartEffect(pageIndex) {
        actions.showPage(pageIndex)
        onStopOrDispose { }
    }
    // The state can still tell of the page before.
    val current = view?.takeIf { it.pageIndex == pageIndex }
    var shown by remember { mutableStateOf<ShownPage?>(null) }
    var undecodable by remember { mutableStateOf<PageImage?>(null) }
    LaunchedEffect(view?.image) {
        val image = view?.image
        val bitmap = image?.let { decode(it) }
        shown = bitmap?.let { ShownPage(it, view.imageIndex ?: pageIndex) }
        undecodable = image.takeIf { bitmap == null }
    }
    val error = current?.error ?: ErrorName.NotEnoughMemory.takeIf { undecodable != null && current?.image === undecodable }
    val isReady = shown?.pageIndex == pageIndex && error == null
    val closeNow by rememberUpdatedState(onClose)
    val turn: (forward: Boolean) -> Unit = { forward -> (pageIndex + if (forward) 1 else -1).takeIf { it in 1..pageCount }?.let(onTurn) }

    CoversScreen()
    BackHandler(onBack = onClose)
    // Like the picture viewer: a plain tap handler, so the backdrop isn't one TalkBack node. Nothing shines through a page that is being drawn.
    Box(Modifier.fillMaxSize().background(c.viewerBackdrop.copy(alpha = 1f)).pointerInput(Unit) { detectTapGestures { closeNow() } }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = LectriceTheme.space.m)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                // Spoken once the page can be seen, and again for each page that is turned to.
                Column(Modifier.weight(1f).padding(start = LectriceTheme.space.xs, end = LectriceTheme.space.m).semantics(mergeDescendants = true) { if (isReady) liveRegion = LiveRegionMode.Polite }) {
                    Text(stringResource(R.string.reader_page_a11y, pageLabel), style = LectriceTheme.type.bodyS, color = c.viewerFg)
                    Text(stringResource(R.string.page_viewer_pdf_page, pageIndex, pageCount), style = LectriceTheme.type.bodyS, color = c.viewerFg)
                }
                ViewerCloseButton(onClose)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (error != null) {
                    PageProblem(error, onRetry = { actions.showPage(pageIndex) })
                } else {
                    shown?.let { page ->
                        ZoomablePicture(
                            bitmap = page.bitmap,
                            width = page.bitmap.width,
                            height = page.bitmap.height,
                            pictureKey = page.pageIndex,
                            description = stringResource(R.string.page_viewer_a11y, pageLabel),
                            onTapBeside = onClose,
                            modifier = Modifier.fillMaxSize().then(if (isReady) Modifier else Modifier.alpha(OLD_PAGE_ALPHA).clearAndSetSemantics { }),
                            onZoomed = { isZoomed -> if (isZoomed) actions.sharpenPage() },
                            onSwipe = turn,
                        )
                    }
                    if (!isReady) Drawing(isSlow = current?.isSlow == true)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = LectriceTheme.space.s), horizontalArrangement = Arrangement.spacedBy(LectriceTheme.space.s), verticalAlignment = Alignment.CenterVertically) {
                TurnButton(forward = false, isEnabled = pageIndex > 1, turn)
                Text(stringResource(R.string.reader_figure_zoom_hint), Modifier.weight(1f), style = LectriceTheme.type.bodyS, color = c.viewerFg, textAlign = TextAlign.Center)
                TurnButton(forward = true, isEnabled = pageIndex < pageCount, turn)
            }
        }
    }
}

@Composable
private fun TurnButton(forward: Boolean, isEnabled: Boolean, onTurn: (forward: Boolean) -> Unit) {
    val c = LectriceTheme.colors
    LectriceIconButton(
        if (forward) LectriceIcons.ChevronRight else LectriceIcons.ChevronLeft,
        stringResource(if (forward) R.string.page_viewer_next else R.string.page_viewer_previous),
        { onTurn(forward) },
        Modifier.alpha(if (isEnabled) 1f else DISABLED_ALPHA),
        tint = c.viewerFg,
        enabled = isEnabled,
    )
}

/** While the page is drawn, or waits because another PDF is being read. */
@Composable
private fun Drawing(isSlow: Boolean) {
    val c = LectriceTheme.colors
    Column(
        Modifier.background(c.viewerControl).padding(LectriceTheme.space.l).widthIn(max = TEXT_WIDTH).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.m),
    ) {
        Spinner(size = LectriceTheme.size.iconL, color = c.viewerFg)
        Text(stringResource(if (isSlow) R.string.page_viewer_waiting else R.string.page_viewer_drawing), style = LectriceTheme.type.body, color = c.viewerFg, textAlign = TextAlign.Center)
    }
}

@Composable
private fun PageProblem(error: ErrorName, onRetry: () -> Unit) {
    val c = LectriceTheme.colors
    Column(Modifier.widthIn(max = TEXT_WIDTH), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.s)) {
        Text(stringResource(error.pageMessage()), Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, style = LectriceTheme.type.body, color = c.viewerFg, textAlign = TextAlign.Center)
        if (error.canTryPageAgain()) LectriceTextButton(stringResource(R.string.reader_try_again), onRetry, color = c.viewerFg, underline = true)
    }
}

/** The core has checked the format and the size. Null: there is no memory for it now. */
private suspend fun decode(image: PageImage): Bitmap? = withContext(Dispatchers.Default) {
    try {
        BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size)
    } catch (tooLarge: OutOfMemoryError) {
        null
    }
}

private const val OLD_PAGE_ALPHA = 0.35f
private const val DISABLED_ALPHA = 0.4f
private val TEXT_WIDTH = 360.dp
