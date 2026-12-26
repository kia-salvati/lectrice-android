package app.lectrice.feature.settings

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.PageLookActions
import app.lectrice.core.model.Paper
import app.lectrice.core.model.ReadyPage
import app.lectrice.core.model.Spacing
import app.lectrice.core.model.TextSize
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy

/** Settings → Reading has all that the page's sheet has. Pictures are left in `build/screens/`, to be looked at. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class SettingsLookTest {
    @get:Rule val compose = createComposeRule()
    private var settings by mutableStateOf(AppSettings())
    private var fontScale by mutableStateOf(1f)
    private val actions: SettingsActions = object : SettingsActions by unused(), PageLookActions {
        override fun setTextSize(size: TextSize) {
            settings = settings.copy(textSize = size)
        }

        override fun setLook(look: PageLook) {
            settings = settings.copy(look = look)
        }

        override fun setKeepScreenOn(on: Boolean) {
            settings = settings.copy(keepScreenOn = on)
        }
    }

    private val backup = object : BackupActions by unused() {}

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            LectriceTheme(settings.look.paper) {
                SettingsScreen(SettingsUiState(settings), actions, onBack = {}, BackupStep.Idle, hasOlderBackup = false, waitingBooks = 0, backup, BackupPickers({}, {}, {}))
            }
        }
    }

    private fun picture(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `size, paper, a ready page and the screen are set here, too`() {
        show()
        compose.onNodeWithText("Clear letters").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Smaller text").performClick()
        compose.onNodeWithContentDescription("Strong contrast").performScrollTo().performClick()
        compose.onNodeWithText("Keep the screen on").performScrollTo().performClick()
        assertEquals(AppSettings(textSize = TextSize.M, look = ReadyPage.ClearLetters.on(PageLook(Paper.Strong)), keepScreenOn = true), settings)
        picture("settings-strong")
    }

    @Test
    fun `with large letters on light, dark and strong paper`() {
        fontScale = 2f
        show()
        compose.onNodeWithText("Change one thing").performScrollTo()
        for (paper in listOf(Paper.Light, Paper.Dark, Paper.Strong, Paper.StrongDark)) {
            settings = settings.copy(look = PageLook(paper))
            picture("settings-200-${paper.id}")
        }
        compose.onNodeWithText("Change one thing").performClick()
        compose.onNodeWithText("Keep the screen on").performScrollTo()
        picture("settings-200-single")
    }

    @Test
    fun `the line under it has the room between words that the book gets`() {
        settings = settings.copy(look = PageLook(spacing = Spacing.Wider))
        show()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("The quick reader turns the page.").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single().layoutInput.text
        val spaces = text.text.indices.filter { text.text[it] == ' ' }
        assertEquals(spaces.map { it to 0.26f }, text.spanStyles.map { it.start to it.item.letterSpacing.value })
    }
}

private inline fun <reified T : Any> unused(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T
