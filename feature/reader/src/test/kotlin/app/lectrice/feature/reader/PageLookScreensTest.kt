package app.lectrice.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import app.lectrice.core.designsystem.LectriceDialog
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.BlockKind
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.Letters
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.PageLookActions
import app.lectrice.core.model.Paper
import app.lectrice.core.model.ReadyPage
import app.lectrice.core.model.TextSize
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** The page in each look, and its sheet: what is pressed shows at once, and pictures of all of it are left behind to be looked at. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h800dp-xhdpi")
class PageLookScreensTest {
    @get:Rule val compose = createComposeRule()
    private var state by mutableStateOf(ReaderUiState())
    private var fontScale by mutableStateOf(1f)
    private var isSheetOpen by mutableStateOf(false)
    private val list = LazyListState()
    private val actions: ReaderActions = object : ReaderActions by unused(), PageLookActions {
        override fun setTextSize(size: TextSize) {
            state = state.copy(textSize = size)
        }

        override fun setLook(look: PageLook) {
            state = state.copy(look = look)
        }

        override fun setKeepScreenOn(on: Boolean) {
            state = state.copy(isScreenKeptOn = on)
        }
    }

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            LectriceTheme(state.look.paper) {
                Box(Modifier.fillMaxSize().background(LectriceTheme.colors.bg)) {
                    TestReaderText(
                        list,
                        shape = TextShape(state.textSize, state.look),
                        current = mixedBlocks[1].sentences[1],
                        quietOthers = state.look.quietOthers,
                        marks = mapOf(1 to mapOf(mixedBlocks[1].sentences[0].id to BookmarkState.Noted)),
                        blocks = mixedBlocks,
                    )
                    if (isSheetOpen) PageLookSheet(state, actions, onDismiss = { isSheetOpen = false })
                }
            }
        }
    }

    private fun picture(name: String) = compose.onRoot().picture(name)

    @Test
    fun `the page on every paper, with quiet paragraphs, and in every letter`() {
        show()
        Paper.entries.forEach { paper ->
            state = state.copy(look = PageLook(paper, quietOthers = true))
            picture("page-${paper.id}-quiet")
        }
        Letters.entries.forEach { letters ->
            state = state.copy(look = PageLook(letters = letters))
            picture("page-letters-${letters.id}")
        }
        ReadyPage.entries.forEach { page ->
            state = state.copy(look = page.on(PageLook(Paper.Cream)))
            picture("page-ready-${page.name}")
        }
        state = state.copy(look = PageLook(letters = Letters.Dyslexic), textSize = TextSize.Largest)
        fontScale = 2f
        picture("page-largest-200")
    }

    /** Only the heard book has a current sentence. */
    @Test
    fun `quiet changes nothing in a book that isn't read`() {
        var quiet by mutableStateOf(false)
        compose.setContent { LectriceTheme(Paper.Light) { TestReaderText(list, quietOthers = quiet) } }
        val before = picture("not-read")
        quiet = true
        assertEquals(true, before.sameAs(picture("not-read-quiet")))
    }

    /** The quiet colour can't be read well enough on the colour of holding. */
    @Test
    fun `the paragraph of a held sentence isn't quiet while its menu is open`() {
        var quiet by mutableStateOf(false)
        compose.setContent {
            LectriceTheme(Paper.Light) { TestReaderText(list, current = mixedBlocks[1].sentences[1], quietOthers = quiet, held = mixedBlocks[2].sentences[0], blocks = mixedBlocks) }
        }
        fun lookOf(words: String) = compose.onNodeWithText(words, substring = true).captureToImage().asAndroidBitmap()
        val held = lookOf("choose a paper")
        val other = lookOf("try the letters")
        quiet = true
        assertEquals(true to false, held.sameAs(lookOf("choose a paper")) to other.sameAs(lookOf("try the letters")))
    }

    /** There a box has the page's own colour, and black doesn't get darker behind a dialog. */
    @Test
    fun `on strong paper a dialog and a box of code have a line around them`() {
        compose.setContent {
            LectriceTheme(Paper.StrongDark) {
                Box(Modifier.fillMaxSize().background(LectriceTheme.colors.bg)) {
                    TestReaderText(list, blocks = mixedBlocks)
                    if (isSheetOpen) LectriceDialog("A question", "What it is about.", onDismiss = {}) {}
                }
            }
        }
        fun leftEdgeOf(description: String) = compose.onNodeWithContentDescription(description).captureToImage().asAndroidBitmap().let { Color(it.getPixel(0, it.height / 2)) }
        val code = leftEdgeOf("Code example")
        isSheetOpen = true
        assertEquals(Color.White to Color.White, code to leftEdgeOf("A question"))
    }

    @Test
    fun `the sheet leaves the text above it in view, and every press shows there at once`() {
        isSheetOpen = true
        show()
        val before = picture("sheet-light")
        compose.onNodeWithText("Airy").performClick()
        compose.onNodeWithText("Airy").assertIsSelected()
        assertEquals(ReadyPage.Airy, ReadyPage.of(state.look))
        assertEquals("the page above changed", false, before.sameAs(picture("sheet-airy")))
        compose.onNodeWithContentDescription("Larger text").performClick()
        assertEquals(TextSize.XL, state.textSize)
        compose.onNodeWithContentDescription("Cream").performClick()
        assertEquals(Paper.Cream, state.look.paper)
        compose.onNodeWithText("Change one thing").performScrollTo().performClick()
        compose.onNodeWithText("Dyslexic").performScrollTo().performClick()
        assertEquals(Letters.Dyslexic to null, state.look.letters to ReadyPage.of(state.look))
        compose.onNodeWithText("Quiet the other paragraphs").performScrollTo().performClick()
        compose.onNodeWithText("Keep the screen on").performScrollTo().performClick()
        assertEquals(true to true, state.look.quietOthers to state.isScreenKeptOn)
        picture("sheet-end")
    }

    @Test
    fun `the sheet with large letters on light, dark and strong paper`() {
        isSheetOpen = true
        fontScale = 2f
        show()
        for (paper in listOf(Paper.Light, Paper.Dark, Paper.Strong, Paper.StrongDark)) {
            state = state.copy(look = PageLook(paper))
            picture("sheet-200-${paper.id}")
        }
        compose.onNodeWithText("Change one thing").performScrollTo().performClick()
        compose.onNodeWithText("Keep the screen on").performScrollTo().assertIsDisplayed()
        picture("sheet-200-end")
    }

    private companion object {
        fun block(index: Int, kind: BlockKind, vararg texts: String, level: Int = 0, boxText: String? = null, chip: String? = null) = ReaderBlock(
            index, index, kind, level, texts.mapIndexed { at, text -> ReaderSentence(index * 10 + at, text) }, boxText, cue = null, chipBeforeBlock = null,
            chipsBeforeSentence = if (chip == null) emptyMap() else mapOf(index * 10 to PageChip(chip, 5)),
        )

        /** Invented, with everything that is read or shown. */
        val mixedBlocks = listOf(
            block(0, BlockKind.Heading, "A page that is easy to read", level = 1),
            block(1, BlockKind.Paragraph, "A page should be quiet.", "The words stand in calm rows, and the eye finds the next one by itself.", "Nothing asks for more than that, “not even” the numbers 0, 1 and 8.", chip = "12"),
            block(2, BlockKind.ListItem, "First, choose a paper that suits the light in the room."),
            block(3, BlockKind.ListItem, "Then try the letters → one after the other."),
            block(4, BlockKind.Heading, "Small print", level = 2),
            block(5, BlockKind.Code, "let page = Page::new();", boxText = "let page = Page::new();\npage.show();"),
            block(6, BlockKind.Caption, "A caption under a picture, in slanted letters."),
            block(7, BlockKind.Footnote, "A footnote says where it was found."),
        ) + testBlocks.map { it.copy(index = it.index + 8, id = it.id + 100, sentences = it.sentences.map { s -> s.copy(id = s.id + 1_000) }) }
    }
}

private inline fun <reified T : Any> unused(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T
