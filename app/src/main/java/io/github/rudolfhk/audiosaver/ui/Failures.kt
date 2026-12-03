package io.github.rudolfhk.audiosaver.ui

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.explain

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
        TechnicalDetails(reason, detail, color)
    }
}

/** One failed file in a list (history, batch): short title + what to do, details on tap. */
@Composable
internal fun FailureLine(label: String, reason: FailureReason, detail: String, modifier: Modifier = Modifier) {
    val e = remember(reason, detail) { reason.explain(detail) }
    val color = MaterialTheme.colorScheme.error
    Column(modifier) {
        Text("✗ $label · ${e.title}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = color)
        Text(e.action, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TechnicalDetails(reason, detail, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TechnicalDetails(reason: FailureReason, detail: String, color: Color) {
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
    }
}
