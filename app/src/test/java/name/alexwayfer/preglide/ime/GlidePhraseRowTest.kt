package name.alexwayfer.preglide.ime

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GlidePhraseRowTest {
    @get:Rule(order = 0)
    val host = ComposeHost()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    @Test
    fun onlyTheCurrentWordUsesTheBestSuggestionsWeight() {
        val phrase = "два новых слова"
        compose.setContent { GlidePhraseRow(phrase, dimPrevious = false) }
        val results = mutableListOf<TextLayoutResult>()

        compose.onNodeWithText(phrase).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read ->
            assertTrue(read(results))
        }

        val layout = results.single().layoutInput
        assertEquals(FontWeight.Normal, layout.style.fontWeight)
        val emphasis = layout.text.spanStyles.single()
        assertEquals(FontWeight.Medium, emphasis.item.fontWeight)
        assertEquals("слова", phrase.substring(emphasis.start, emphasis.end))
    }

    @Test
    fun dimmingUsesTheThemeColorOnlyBeforeTheCurrentWord() {
        val phrase = "два новых. Слова"
        val colors = darkColorScheme()
        compose.setContent {
            MaterialTheme(colorScheme = colors) { GlidePhraseRow(phrase) }
        }
        val results = mutableListOf<TextLayoutResult>()

        compose.onNodeWithText(phrase).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read ->
            assertTrue(read(results))
        }

        val layout = results.single().layoutInput
        assertEquals(colors.onSurface, layout.style.color)
        assertEquals(FontWeight.Normal, layout.style.fontWeight)
        val dimmed = layout.text.spanStyles.single()
        assertEquals(colors.onSurfaceVariant, dimmed.item.color)
        assertEquals(null, dimmed.item.fontWeight)
        assertEquals("два новых. ", phrase.substring(dimmed.start, dimmed.end))
    }

    @Test
    fun aFittingPhraseIsCenteredAndAnOverflowingPhraseSlidesToItsEnd() {
        val short = "два слова"
        val fitting = "два новых слова"
        // The test renderer can measure Latin and Cyrillic glyphs as one pixel each.
        val long = List(6) { "два слова и ещё много слов, которые идут за ними" }.joinToString(" ")
        var text by mutableStateOf(short)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.size(180.dp, 40.dp).testTag("strip")) { GlidePhraseRow(text) }
        }
        val strip = compose.onNodeWithTag("strip").getUnclippedBoundsInRoot()
        val first = compose.onNodeWithText(short).getUnclippedBoundsInRoot()
        assertEquals((strip.left + strip.right).value, (first.left + first.right).value, 2f)

        show { text = fitting }
        val centered = compose.onNodeWithText(fitting).getUnclippedBoundsInRoot()
        assertEquals((strip.left + strip.right).value, (centered.left + centered.right).value, 2f)

        show { text = long }
        val start = compose.onNodeWithText(long).getUnclippedBoundsInRoot()
        compose.mainClock.advanceTimeBy(64)
        val moving = compose.onNodeWithText(long).getUnclippedBoundsInRoot()
        compose.mainClock.advanceTimeBy(200)
        val settled = compose.onNodeWithText(long).getUnclippedBoundsInRoot()

        assertTrue("Start: $start, moving: $moving, settled: $settled", start.left > moving.left)
        assertTrue("Moving: $moving, settled: $settled", moving.left > settled.left)
        assertTrue("Settled: $settled, strip: $strip", settled.left < strip.left)
        assertEquals((strip.right - 12.dp).value, settled.right.value, 1f)
    }

    private fun show(change: () -> Unit) {
        compose.runOnIdle {
            change()
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
    }
}
