package name.alexwayfer.preglide.settings

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import kotlinx.coroutines.flow.MutableStateFlow
import name.alexwayfer.preglide.ime.ComposeHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StepSliderUiTest {
    @get:Rule(order = 0)
    val host = ComposeHost()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    @Test
    fun choosingAStopMovesTheThumbAndSavesItWithoutWaitingForTheStore() {
        val stored = MutableStateFlow(10)
        val picks = mutableListOf<Int>()
        val ticks = mutableListOf<Int>()
        compose.setContent {
            StepSliderSection("Height", 10..30 step 5, stored, { "$it px" }, { picks += it }, feel = { ticks += it })
        }

        val slider = compose.onNode(hasContentDescription("Height"))
        slider.performSemanticsAction(SemanticsActions.SetProgress) { set -> assertTrue(set(20f)) }

        val semantics = slider.fetchSemanticsNode().config
        assertEquals(20f, semantics[SemanticsProperties.ProgressBarRangeInfo].current)
        assertEquals("20 px", semantics[SemanticsProperties.StateDescription])
        assertEquals(listOf(20), picks)
        assertEquals(listOf(20), ticks)
        assertEquals(10, stored.value)
    }
}
