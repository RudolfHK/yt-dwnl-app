package io.github.rudolfhk.audiosaver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.update.UpdateAdvice
import io.github.rudolfhk.audiosaver.engine.newpipe.NewPipeExtractionEngine
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What an error card can offer while this version's extractor is out of date. */
internal class UpdateOffer(
    val advice: UpdateAdvice,
    /** "Install updates automatically" is on already. */
    val autoUpdates: Boolean,
    /** Android 12 and newer still wait for "Install unknown apps". */
    val needsPermission: Boolean,
    val onTurnOn: () -> Unit,
    val onAllow: () -> Unit,
    /** Null: there is no newer app version yet, or it is being installed. */
    val onUpdateNow: (() -> Unit)?,
)

/** Under an error that an old extractor may cause: why an update helps, and automatic updates with one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateNote(offer: UpdateOffer, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    painterResource(R.drawable.ic_info),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(stringResource(R.string.advice_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Text(reason(offer.advice), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(if (offer.autoUpdates) R.string.advice_on else R.string.advice_off), style = MaterialTheme.typography.bodySmall)
            if (offer.autoUpdates && offer.needsPermission) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.settings_auto_install_permission),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = offer.onAllow) { Text(stringResource(R.string.update_allow)) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!offer.autoUpdates) Button(onClick = offer.onTurnOn) { Text(stringResource(R.string.advice_turn_on)) }
                offer.onUpdateNow?.let { update -> OutlinedButton(onClick = update) { Text(stringResource(R.string.advice_update_now)) } }
            }
        }
    }
}

@Composable
private fun reason(advice: UpdateAdvice): String {
    val release = advice.release
    return when {
        release != null -> stringResource(R.string.advice_release, release.tag.removePrefix("v"))
        advice.certain -> stringResource(R.string.advice_extractor)
        else -> {
            val from = LocalDate.parse(NewPipeExtractionEngine.EXTRACTOR_DATE).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            stringResource(R.string.advice_age, from)
        }
    }
}
