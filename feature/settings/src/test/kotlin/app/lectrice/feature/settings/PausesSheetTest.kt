package app.lectrice.feature.settings

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.model.AppSettings
import app.lectrice.core.model.PageLook
import app.lectrice.core.model.Paper
import app.lectrice.core.model.PauseStyle
import app.lectrice.core.model.SettingsStore
import app.lectrice.core.model.Voice
import app.lectrice.core.model.VoiceGender
import app.lectrice.core.model.VoiceLanguage
import app.lectrice.core.model.VoiceModelInfo
import app.lectrice.core.model.VoiceRepository
import app.lectrice.core.model.VoiceSamplePlayer
import app.lectrice.core.model.VoiceSampleState
import app.lectrice.core.model.VoiceSampleState.Phase
import app.lectrice.core.model.Voices
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** Settings → Pauses: each choice can be heard before it is made. Pictures are left in `build/screens/`, to be looked at. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class PausesSheetTest {
    @get:Rule val compose = createComposeRule()
    private val settings = object : SettingsStore by unused() {
        override val settings = MutableStateFlow(AppSettings(voiceId = "bf_emma"))
        override fun update(change: (AppSettings) -> AppSettings) {
            settings.value = change(settings.value)
        }
    }

    /** What was asked for; null: that the sample ends. */
    private val asked = mutableListOf<Pair<String, PauseStyle?>?>()
    private val samples = object : VoiceSamplePlayer {
        override val state = MutableStateFlow(VoiceSampleState())
        override fun play(voiceId: String, pauses: PauseStyle?) {
            asked += voiceId to pauses
            state.value = VoiceSampleState(voiceId, Phase.Loading, pauses)
        }

        override fun stop() {
            asked += null
            state.value = VoiceSampleState()
        }
    }
    private val backup = object : BackupActions by unused() {}
    private var voices = listOf("af_heart", "bf_emma")
    private var fontScale by mutableStateOf(1f)
    private var isOpen by mutableStateOf(true)
    private lateinit var goBack: () -> Unit

    private fun show() {
        val platform = object : SettingsPlatform by unused() {
            override suspend fun modelSummary() = "Fast"
            override suspend fun activeModel(): VoiceModelInfo? = null
            override suspend fun storageSummary() = "1.2 GB used"
            override fun versionLine() = "Version 0"
        }
        val list = object : VoiceRepository {
            override suspend fun listVoices() = voices.map { Voice(it, it.substringAfter('_').replaceFirstChar(Char::uppercase), VoiceLanguage.EnUs, VoiceGender.Female) }
        }
        val model = SettingsViewModel(settings, list, samples, platform, unused())
        compose.setContent {
            val state by model.uiState.collectAsState()
            val back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            goBack = { compose.runOnUiThread(back::onBackPressed) }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                LectriceTheme(state.settings.look.paper) {
                    if (isOpen) SettingsScreen(state, model, onBack = {}, BackupStep.Idle, hasOlderBackup = false, waitingBooks = 0, backup, BackupPickers({}, {}, {}))
                }
            }
        }
        compose.onNodeWithText("Pauses").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun choice(name: String): SemanticsNodeInteraction = compose.onNode(hasText(name) and hasClickAction())

    private fun speaker(words: String) = compose.onNodeWithContentDescription(words)

    @Test
    fun `a press on a row chooses, and Natural is the first choice`() {
        show()
        choice("Short").assertIsNotSelected()
        choice("Natural").assertIsSelected()
        choice("Long").performClick()
        compose.waitForIdle()
        assertEquals(PauseStyle.Long, settings.settings.value.pauses)
        speaker("Hear Long").assertDoesNotExist()
        compose.onNodeWithText("Long · between sentences and titles").assertIsDisplayed()
        assertEquals("nobody has asked for a sample", emptyList<Any>(), asked.filterNotNull())
    }

    @Test
    fun `each of them is heard in the chosen voice before it is chosen`() {
        show()
        for (style in PauseStyle.entries) speaker("Hear ${style.name}").performClick()
        assertEquals(PauseStyle.entries.map { "bf_emma" to it }, asked)
        assertEquals(PauseStyle.Natural, settings.settings.value.pauses)
    }

    @Test
    fun `in a model without the chosen voice it is heard in the one that reads instead`() {
        voices = listOf("af_heart")
        show()
        speaker("Hear Natural").performClick()
        assertEquals(listOf(Voices.DEFAULT_VOICE_ID to PauseStyle.Natural), asked)
    }

    @Test
    fun `another press ends the sample, while it is made and while it plays`() {
        show()
        speaker("Hear Long").performClick()
        assertEquals("stop", speaker("Making a sample of Long").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        speaker("Making a sample of Long").performClick()
        speaker("Hear Long").performClick()
        samples.state.value = samples.state.value.copy(phase = Phase.Playing)
        speaker("Playing a sample of Long").performClick()
        speaker("Hear Long").assertIsDisplayed()
        assertEquals(listOf("bf_emma" to PauseStyle.Long, null, "bf_emma" to PauseStyle.Long, null), asked)
    }

    @Test
    fun `the sample ends with the sheet, and with the page`() {
        for (leave in listOf<() -> Unit>({ goBack() }, { choice("Short").performClick() }, { isOpen = false })) {
            if (!isOpen) isOpen = true
            if (asked.isEmpty()) show() else compose.onNodeWithText("Pauses").performScrollTo().performClick()
            speaker("Hear Long").performClick()
            asked.clear()
            leave()
            compose.waitForIdle()
            assertEquals(listOf(null), asked)
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-xhdpi")
    fun `on its side, with the largest letters, all of it can be scrolled to`() {
        fontScale = 2f
        show()
        for (style in PauseStyle.entries) speaker("Hear ${style.name}").performScrollTo().assertIsDisplayed()
        compose.picture("pauses-land-200")
        choice("Long").performClick()
        assertEquals(PauseStyle.Long, settings.settings.value.pauses)
    }

    @Test
    fun `nothing is cut off, and all can be pressed`() {
        show()
        speaker("Hear Long").performClick()
        for ((scale, name) in listOf(1f to "100", 2f to "200")) for (paper in Paper.entries) {
            fontScale = scale
            settings.update { it.copy(look = PageLook(paper)) }
            compose.waitForIdle()
            compose.picture("pauses-$name-${paper.id}")
            for (style in PauseStyle.entries) {
                choice(style.name).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                compose.onNode(hasContentDescription(style.name, substring = true) and hasClickAction() and !hasText(style.name)).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            }
            if (scale > 1) compose.picture("pauses-$name-${paper.id}-end")
        }
    }
}

private inline fun <reified T : Any> unused(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not used here") } as T
