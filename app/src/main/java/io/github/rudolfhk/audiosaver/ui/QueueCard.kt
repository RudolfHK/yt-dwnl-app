package io.github.rudolfhk.audiosaver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.link.VideoId

/** "Up next": single videos waiting behind the current download, each removable. */
@Composable
internal fun QueueCard(waiting: List<QueuedItem>, onRemove: (VideoId) -> Unit, onClear: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.queue_title, waiting.size), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.queue_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                if (waiting.size > 1) TextButton(onClick = onClear) { Text(stringResource(R.string.queue_clear)) }
            }
            waiting.forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${index + 1}. " + (item.title ?: "youtu.be/${item.videoId.value}"),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(formatSummary(item), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                    IconButton(onClick = { onRemove(item.videoId) }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.queue_remove))
                    }
                }
            }
        }
    }
}

@Composable
private fun formatSummary(item: QueuedItem): String = when {
    item.audio && item.video != null -> stringResource(R.string.queue_format_both, item.video.label)
    item.video != null -> stringResource(R.string.queue_format_video, item.video.label)
    else -> stringResource(R.string.queue_format_audio)
}
