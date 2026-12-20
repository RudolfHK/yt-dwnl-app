package io.github.rudolfhk.audiosaver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.download.ParallelFormat
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.pipeline.VideoResult

@OptIn(ExperimentalLayoutApi::class) // FlowRow; a no-op on Compose versions where it is stable
@Composable
internal fun StatusCard(state: DownloadState, actions: MainActions, updateHint: String? = null) {
    val context = LocalContext.current
    val onCancel = actions::onCancel
    val onRetry = actions::onRetry
    if (state is DownloadState.Idle) return
    val isError = state is DownloadState.Failed
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (isError) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (state) {
                is DownloadState.Resolving -> {
                    PhaseHeader(stringResource(R.string.phase_resolving), subtitle = state.videoId.value)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    CancelRow(onCancel)
                }

                is DownloadState.Downloading -> {
                    PhaseHeader(
                        stringResource(
                            when {
                                state.videoOnly -> R.string.phase_downloading_video_only
                                state.withVideo -> R.string.phase_downloading_video
                                else -> R.string.phase_downloading
                            },
                        ),
                        subtitle = state.title,
                    )
                    val fraction = state.fraction
                    if (fraction != null) {
                        // Real percentage only when the size is actually known...
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Text(
                            stringResource(
                                R.string.progress_known,
                                (fraction * 100).toInt(),
                                formatBytes(state.bytesDownloaded),
                                formatBytes(state.totalBytes ?: 0),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        // ...otherwise an honest indeterminate bar, never a made-up number.
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.progress_unknown, formatBytes(state.bytesDownloaded)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    // Speed and time left: only once there's a second of data to base them on.
                    transferText(context, state.bytesPerSecond, state.secondsLeft)?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                    }
                    // Parallel chunk downloads (when on): connections in use and the measured gain.
                    state.connections?.let {
                        Text(ParallelFormat.live(it, state.bytesPerSecond), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    }
                    CancelRow(onCancel)
                }

                is DownloadState.Saving -> {
                    PhaseHeader(stringResource(R.string.phase_saving), subtitle = state.title)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                is DownloadState.Merging -> {
                    PhaseHeader(stringResource(R.string.phase_merging), subtitle = state.title)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    CancelRow(onCancel)
                }

                is DownloadState.Processing -> {
                    PhaseHeader(stringResource(state.step.label), subtitle = state.title)
                    val fraction = state.fraction
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        stepProgressText(context, fraction, state.secondsLeft)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    CancelRow(onCancel)
                }

                is DownloadState.Done -> {
                    state.saved?.let { saved ->
                        PhaseHeader("✓ " + stringResource(R.string.saved_title), subtitle = saved.displayName)
                        Text(
                            stringResource(R.string.saved_location, saved.location, formatBytes(saved.sizeBytes)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        state.taggingWarning?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                        state.lyrics?.let { lrc ->
                            Text(stringResource(R.string.lyrics_saved, lrc.displayName, lrc.location), style = MaterialTheme.typography.bodySmall)
                        }
                        state.lyricsNote?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        FileButtons(saved, actions)
                    }
                    when (val video = state.video) {
                        is VideoResult.Saved -> {
                            if (state.saved != null) HorizontalDivider()
                            PhaseHeader("✓ " + stringResource(R.string.video_saved_title, video.height), subtitle = video.saved.displayName)
                            Text(
                                stringResource(R.string.saved_location, video.saved.location, formatBytes(video.saved.sizeBytes)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            video.warning?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                            video.connections?.let {
                                Text(ParallelFormat.result(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            }
                            video.subtitles?.let { srt ->
                                Text(stringResource(R.string.subtitles_saved, srt.displayName, srt.location), style = MaterialTheme.typography.bodySmall)
                            }
                            video.subtitleNote?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            FileButtons(video.saved, actions)
                        }
                        is VideoResult.Failed -> {
                            if (state.saved != null) HorizontalDivider()
                            Text(
                                stringResource(R.string.video_failed_header),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            FailureBody(video.reason, video.detail, color = MaterialTheme.colorScheme.onSurface, videoId = state.videoId.value)
                            OutlinedButton(onClick = { actions.onRetryVideo(state.videoId) }) { Text(stringResource(R.string.retry_video)) }
                        }
                        null -> Unit
                    }
                }

                is DownloadState.Failed -> {
                    // Plain words first; the original message stays one tap away for bug reports.
                    FailureBody(
                        state.reason,
                        state.detail,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        extraHint = updateHint?.takeIf { state.reason == FailureReason.EXTRACTOR_BROKEN },
                        videoId = state.videoId.value,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { onRetry(state.videoId) }) { Text(stringResource(R.string.retry)) }
                        if (!state.reason.retryable) {
                            Text(
                                stringResource(R.string.retry_unlikely),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                is DownloadState.Cancelled -> {
                    Text(stringResource(R.string.cancelled))
                    OutlinedButton(onClick = { onRetry(state.videoId) }) { Text(stringResource(R.string.retry)) }
                }

                DownloadState.Idle -> Unit
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FileButtons(saved: SavedAudio, actions: MainActions) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { actions.onPlay(saved) }) { Text(stringResource(R.string.play)) }
        OutlinedButton(onClick = { actions.onShare(saved) }) { Text(stringResource(R.string.share)) }
        OutlinedButton(onClick = { actions.onOpenFolder(saved) }) { Text(stringResource(R.string.open_folder)) }
    }
}

@Composable
internal fun PhaseHeader(title: String, subtitle: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CancelRow(onCancel: () -> Unit) {
    TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
}
