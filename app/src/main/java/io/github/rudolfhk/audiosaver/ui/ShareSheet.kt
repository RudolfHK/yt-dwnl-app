package io.github.rudolfhk.audiosaver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.history.HistoryLog
import io.github.rudolfhk.audiosaver.core.history.savedFiles
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.AudioFormat

/**
 * The quick sheet for a shared video link: what to save (the same remembered choice as in the
 * app), whether it was saved before, and Download. Everything else stays in the full app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    videoId: VideoId,
    formats: FormatChoice,
    audioFormat: AudioFormat,
    history: HistoryLog,
    /** Something runs already: this one joins the queue. */
    busy: Boolean,
    onDownload: () -> Unit,
    onOpenApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val audio by formats.audio.collectAsStateWithLifecycle()
    val video by formats.video.collectAsStateWithLifecycle()
    val quality by formats.quality.collectAsStateWithLifecycle()
    // The history loads in the background on a cold start: follow it so the warning still appears.
    val entries by history.entries.collectAsStateWithLifecycle()
    val previous = entries.filter { it.videoId == videoId.value && it.savedFiles.isNotEmpty() }
    val title = entries.firstOrNull { it.videoId == videoId.value }?.title

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.share_sheet_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        title ?: "youtu.be/${videoId.value}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            FormatChooser(
                enabled = true,
                audioFormat = audioFormat,
                audio = audio,
                video = video,
                quality = quality,
                onAudio = formats::setAudio,
                onVideo = formats::setVideo,
                onQuality = formats::setQuality,
            )
            previous.firstOrNull()?.let { last ->
                Text(
                    pluralStringResource(R.plurals.share_saved_before, previous.size, formatDate(last.timeMillis), previous.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
            if (busy) {
                Text(stringResource(R.string.share_busy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onOpenApp) { Text(stringResource(R.string.share_open_app)) }
                Spacer(Modifier.weight(1f))
                Button(onClick = onDownload, enabled = audio || video) {
                    Text(stringResource(if (busy) R.string.add_to_queue else R.string.share_download))
                }
            }
        }
    }
}
