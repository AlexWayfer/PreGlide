package name.alexwayfer.preglide.settings

import android.app.Activity
import android.app.Application
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import name.alexwayfer.preglide.diagnostics.DiagnosticReportActivity
import name.alexwayfer.preglide.ime.ComposeHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS-w420dp-h900dp")
class DiagnosticsPageTest {
    @get:Rule(order = 0)
    val host = ComposeHost()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    @Test
    fun theSettingsEntryOpensDiagnostics() {
        var opened: SettingsPage? = null
        compose.setContent { DiagnosticsMenuEntry { opened = it } }

        compose.onNodeWithText("Diagnostics").performClick()

        assertEquals(SettingsPage.Diagnostics, opened)
    }

    @Test
    fun diagnosticsShowsTheTraceActionBesideTheReportWhenItIsAvailable() {
        lateinit var activity: Activity
        compose.setContent {
            activity = checkNotNull(LocalActivity.current)
            DiagnosticsPage(onBack = {}, glideTrace = { Text("Save glide trace") })
        }

        compose.onNodeWithText("Diagnostics").assertIsDisplayed()
        compose.onNodeWithText("Save glide trace").assertIsDisplayed()
        compose.onNodeWithText("Send report").performClick()

        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(DiagnosticReportActivity::class.java.name, intent.component?.className)
        assertTrue(intent.getBooleanExtra("with_app_log", false))
    }

    @Test
    fun helpShowsGesturesAndLicenses() {
        compose.setContent { HelpPage(onOpen = {}, onBack = {}) }

        compose.onNodeWithText("Gestures").assertIsDisplayed()
        compose.onNodeWithText("Licenses").assertIsDisplayed()
        compose.onNodeWithText("Save glide trace").assertDoesNotExist()
    }
}
