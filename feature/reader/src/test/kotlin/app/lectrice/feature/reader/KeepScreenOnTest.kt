package app.lectrice.feature.reader

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The screen stays on only with the switch, and each thing that ends the reading along ends it at once. */
@RunWith(RobolectricTestRunner::class)
class KeepScreenOnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val along = ReadingAlong(isWanted = true, isHeard = true, follows = true, isListenOpen = false, isLocked = false)
    private var reading by mutableStateOf(along)
    private var isShown by mutableStateOf(true)
    private lateinit var view: View

    private fun show() = compose.setContent {
        view = LocalView.current
        if (isShown) KeepScreenOn(reading)
    }

    private fun isOn() = compose.runOnIdle { view.keepScreenOn }

    @Test
    fun `it is on while it reads and the page follows, or the Listen view is open`() {
        show()
        val cases = mapOf(
            along to true,
            along.copy(follows = false, isListenOpen = true) to true,
            along.copy(isWanted = false) to false,
            // A pause, a call, the sleep timer, another book.
            along.copy(isHeard = false) to false,
            along.copy(follows = false) to false,
            along.copy(isListenOpen = true, isLocked = true) to false,
        )
        assertEquals(cases, cases.mapValues { (case, _) -> reading = case; isOn() })
    }

    @Test
    fun `leaving the reader ends it`() {
        show()
        assertEquals(true, isOn())
        isShown = false
        assertEquals(false, isOn())
    }

    @Test
    fun `another app in front ends it, and coming back brings it back`() {
        show()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertEquals(false, isOn())
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals(true, isOn())
    }
}
