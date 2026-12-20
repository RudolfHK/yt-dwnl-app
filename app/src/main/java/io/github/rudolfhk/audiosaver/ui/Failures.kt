package io.github.rudolfhk.audiosaver.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.BuildConfig
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.engine.BugReport
import io.github.rudolfhk.audiosaver.core.engine.DeviceInfo
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.explain
import io.github.rudolfhk.audiosaver.engine.newpipe.NewPipeExtractionEngine

/**
 * A failure in plain words - what happened, what to do - with the original message one tap away
 * ("Technical details", selectable so it can be pasted into a bug report).
 */
@Composable
internal fun FailureBody(
    reason: FailureReason,
    detail: String,
    color: Color,
    modifier: Modifier = Modifier,
    /** Shown in bold under the explanation, e.g. "a newer app version is available". */
    extraHint: String? = null,
    showTitle: Boolean = true,
    /** Goes into the copied bug report. */
    videoId: String? = null,
) {
    val e = remember(reason, detail) { reason.explain(detail) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showTitle) Text(e.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color)
        Text(e.explanation, style = MaterialTheme.typography.bodyMedium, color = color)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(stringResource(R.string.failure_what_to_do)) }
                append(" ")
                append(e.action)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = color,
        )
        extraHint?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = color) }
        TechnicalDetails(reason, detail, color, videoId)
    }
}

/** One failed file in a list (history, batch): short title + what to do, details on tap. */
@Composable
internal fun FailureLine(label: String, reason: FailureReason, detail: String, modifier: Modifier = Modifier, videoId: String? = null) {
    val e = remember(reason, detail) { reason.explain(detail) }
    val color = MaterialTheme.colorScheme.error
    Column(modifier) {
        Text("✗ $label · ${e.title}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = color)
        Text(e.action, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TechnicalDetails(reason, detail, MaterialTheme.colorScheme.onSurfaceVariant, videoId)
    }
}

@Composable
private fun TechnicalDetails(reason: FailureReason, detail: String, color: Color, videoId: String?) {
    val context = LocalContext.current
    var open by rememberSaveable(reason, detail) { mutableStateOf(false) }
    TextButton(onClick = { open = !open }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
        Text(
            stringResource(if (open) R.string.technical_details_hide else R.string.technical_details_show),
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
    if (open) {
        SelectionContainer {
            Text(
                "${reason.userTitle} (${reason.name})\n$detail",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = color,
            )
        }
        // Everything a bug report needs in one tap. It only goes where the user pastes it.
        TextButton(
            onClick = { copyBugReport(context, BugReport.text(deviceInfo(context), reason, detail, videoId)) },
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        ) {
            Text(stringResource(R.string.technical_details_copy), style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

/** This install, for bug reports: versions and the device model, nothing about the user. */
internal fun deviceInfo(context: Context) = DeviceInfo(
    appVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?",
    buildDate = BuildConfig.BUILD_DATE,
    extractorVersion = NewPipeExtractionEngine.EXTRACTOR_VERSION,
    androidRelease = Build.VERSION.RELEASE,
    sdk = Build.VERSION.SDK_INT,
    device = "${Build.MANUFACTURER} ${Build.MODEL}",
)

private fun copyBugReport(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.technical_details_clip_label), text))
    // Android 13+ confirms copies itself.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.technical_details_copied, Toast.LENGTH_SHORT).show()
    }
}
