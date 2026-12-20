package io.github.rudolfhk.audiosaver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.pipeline.AudioFormat
import io.github.rudolfhk.audiosaver.core.video.VideoQuality

/**
 * What a single link produces: audio, video or both - equal choices. With neither selected the
 * download button is disabled and a hint says why. The quality chips only matter for the video.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FormatChooser(
    enabled: Boolean,
    audioFormat: AudioFormat,
    audio: Boolean,
    video: Boolean,
    quality: VideoQuality,
    onAudio: (Boolean) -> Unit,
    onVideo: (Boolean) -> Unit,
    onQuality: (VideoQuality) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val audioHint = when (audioFormat) {
            AudioFormat.M4A -> R.string.format_audio_hint
            AudioFormat.OPUS -> R.string.format_audio_hint_opus
            AudioFormat.MP3 -> R.string.format_audio_hint_mp3
        }
        FormatRow(
            stringResource(R.string.format_audio, audioFormat.label),
            stringResource(audioHint) + " " + stringResource(R.string.format_change_hint),
            audio, enabled, onAudio,
        )
        FormatRow(stringResource(R.string.format_video), stringResource(R.string.format_video_hint), video, enabled, onVideo)
        if (video) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 48.dp)) {
                VideoQuality.entries.forEach { option ->
                    FilterChip(
                        selected = option == quality,
                        onClick = { onQuality(option) },
                        enabled = enabled,
                        label = { Text(option.label) },
                    )
                }
            }
        }
        if (!audio && !video) {
            Text(stringResource(R.string.format_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun FormatRow(title: String, hint: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
