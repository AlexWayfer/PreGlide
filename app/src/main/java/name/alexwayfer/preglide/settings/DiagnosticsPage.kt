package name.alexwayfer.preglide.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import name.alexwayfer.preglide.BuildConfig
import name.alexwayfer.preglide.R
import name.alexwayfer.preglide.diagnostics.diagnosticReportIntent

@Composable
internal fun DiagnosticsMenuEntry(onOpen: (SettingsPage) -> Unit) {
    val hint = if (BuildConfig.LOCAL_TRACING) {
        R.string.settings_diagnostics_glide_hint
    } else {
        R.string.settings_diagnostics_hint
    }
    PageEntry(
        R.drawable.ic_bug_report,
        stringResource(R.string.settings_diagnostics),
        stringResource(hint),
        { onOpen(SettingsPage.Diagnostics) },
    )
}

/** Reporting a problem by hand and, in builds that keep a trace, exporting the trace separately. */
@Composable
internal fun DiagnosticsPage(onBack: () -> Unit, glideTrace: @Composable () -> Unit) {
    val context = LocalContext.current
    SettingsListPage(stringResource(R.string.settings_diagnostics), onBack) {
        ActionEntry(
            R.drawable.ic_bug_report,
            stringResource(R.string.diagnostics_send),
            stringResource(R.string.diagnostics_send_hint),
        ) { context.startActivity(diagnosticReportIntent(context, withAppLog = true)) }
        glideTrace()
    }
}
