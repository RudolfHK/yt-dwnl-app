package io.github.rudolfhk.audiosaver.ui

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.audio.TimeCodes
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.history.savedFiles
import io.github.rudolfhk.audiosaver.core.history.savedSummary
import io.github.rudolfhk.audiosaver.core.pipeline.ProcessingStep
import io.github.rudolfhk.audiosaver.core.pipeline.TagProposal
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import io.github.rudolfhk.audiosaver.core.update.UpdateStatus
import io.github.rudolfhk.audiosaver.update.InstallState

/** Content column width on tablets and in landscape: wider lines are hard to read. */
internal val CONTENT_MAX_WIDTH: Dp = 720.dp

/** Width from which the history sits next to the main screen instead of replacing it. */
internal val TWO_PANE_MIN_WIDTH: Dp = 840.dp

@get:StringRes
internal val ProcessingStep.label: Int
    get() = when (this) {
        ProcessingStep.WAITING_FOR_TAGS -> R.string.phase_waiting_tags
        ProcessingStep.ANALYZING -> R.string.phase_analyzing
        ProcessingStep.ENCODING_MP3 -> R.string.phase_encoding_mp3
        ProcessingStep.REMUXING_OPUS -> R.string.phase_remuxing_opus
    }

/** The start/end fields of "Cut start and end" for a single link. */
@Composable
internal fun TrimFields(start: String, end: String, error: String?, enabled: Boolean, onStart: (String) -> Unit, onEnd: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.trim_title), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next)
            OutlinedTextField(
                start, onStart, Modifier.weight(1f),
                enabled = enabled, singleLine = true, isError = error != null,
                label = { Text(stringResource(R.string.trim_start)) }, placeholder = { Text("0:00") }, keyboardOptions = keyboard,
            )
            OutlinedTextField(
                end, onEnd, Modifier.weight(1f),
                enabled = enabled, singleLine = true, isError = error != null,
                label = { Text(stringResource(R.string.trim_end)) }, placeholder = { Text("—") }, keyboardOptions = keyboard,
            )
        }
        Text(
            error ?: stringResource(R.string.trim_hint),
            style = MaterialTheme.typography.bodySmall,
            color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Null when the fields are fine, else what's wrong. */
internal fun trimError(start: String, end: String): String? =
    try {
        TimeCodes.range(start, end)
        null
    } catch (e: IllegalArgumentException) {
        e.message ?: "Invalid time"
    }

/**
 * "Edit tags before saving". Shown while the download runs; Save hands the edited tags to the
 * pipeline, Cancel cancels the download. Dismissing by tapping outside is disabled on purpose:
 * it would be unclear whether that saves or cancels.
 */
@Composable
internal fun TagReviewDialog(proposal: TagProposal, onSave: (TrackMetadata) -> Unit, onCancelDownload: () -> Unit) {
    val md = proposal.metadata
    var title by rememberSaveable(proposal) { mutableStateOf(md.title) }
    var artist by rememberSaveable(proposal) { mutableStateOf(md.artist.orEmpty()) }
    var album by rememberSaveable(proposal) { mutableStateOf(md.album.orEmpty()) }
    val titleOk = title.isNotBlank()
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.review_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.review_video_title, proposal.videoTitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val words = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next)
                OutlinedTextField(
                    title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = words,
                    label = { Text(stringResource(R.string.review_field_title)) },
                    isError = !titleOk,
                    supportingText = if (titleOk) null else { { Text(stringResource(R.string.review_title_required)) } },
                )
                OutlinedTextField(
                    artist, { artist = it }, Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = words,
                    label = { Text(stringResource(R.string.review_field_artist)) },
                )
                OutlinedTextField(
                    album, { album = it }, Modifier.fillMaxWidth(), singleLine = true, keyboardOptions = words,
                    label = { Text(stringResource(R.string.review_field_album)) },
                )
                Text(stringResource(R.string.review_downloading), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = titleOk,
                onClick = {
                    onSave(
                        md.copy(
                            title = title.trim(),
                            artist = artist.trim().ifEmpty { null },
                            album = album.trim().ifEmpty { null },
                        ),
                    )
                },
            ) { Text(stringResource(R.string.review_save)) }
        },
        dismissButton = { TextButton(onClick = onCancelDownload) { Text(stringResource(R.string.review_cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateCard(status: UpdateStatus, summary: String, install: InstallState, auto: AutoInstall, actions: MainActions) {
    val onCard = MaterialTheme.colorScheme.onSecondaryContainer
    val app = status.appUpdate?.takeIf { it.apk != null }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.update_title), style = MaterialTheme.typography.titleSmall, color = onCard)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = onCard)
            if (app != null) {
                InstallProgress(install, onCard)
                if (install is InstallState.Idle) AutoInstallHint(auto, actions::onAllowInstalls)
            }
            // Wraps: three buttons don't fit next to each other on most phones.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                when {
                    app == null -> Unit
                    install is InstallState.Idle -> Button(onClick = { actions.onInstallUpdate(app) }) { Text(stringResource(R.string.update_install)) }
                    install is InstallState.NeedsPermission -> Button(onClick = actions::onAllowInstalls) { Text(stringResource(R.string.update_allow)) }
                    install is InstallState.Failed && !install.differentKey ->
                        Button(onClick = { actions.onInstallUpdate(app) }) { Text(stringResource(R.string.update_try_again)) }
                    else -> Unit
                }
                val busy = app != null && (install is InstallState.Downloading || install is InstallState.Checking || install is InstallState.NeedsPermission)
                if (busy) {
                    TextButton(onClick = actions::onCancelInstall) { Text(stringResource(R.string.cancel)) }
                } else if (install !is InstallState.WaitingForAndroid || app == null) {
                    (status.appUpdate ?: status.newerExtractor)?.url?.takeIf { it.isNotBlank() }?.let { url ->
                        OutlinedButton(onClick = { actions.onOpenUpdate(url) }) { Text(stringResource(R.string.update_open)) }
                    }
                    TextButton(onClick = { actions.onDismissUpdate(status) }) { Text(stringResource(R.string.update_dismiss)) }
                }
            }
        }
    }
}

@Composable
private fun InstallProgress(install: InstallState, color: Color) {
    val context = LocalContext.current
    when (install) {
        InstallState.Idle -> Unit
        is InstallState.Downloading -> {
            val done = Formatter.formatShortFileSize(context, install.doneBytes)
            val total = install.totalBytes
            if (total != null && total > 0) {
                LinearProgressIndicator(progress = { (install.doneBytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.update_downloading, done, Formatter.formatShortFileSize(context, total)), style = MaterialTheme.typography.bodySmall, color = color)
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.update_downloading_unknown, done), style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
        InstallState.Checking -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.update_checking), style = MaterialTheme.typography.bodySmall, color = color)
        }
        InstallState.NeedsPermission -> Text(stringResource(R.string.update_permission), style = MaterialTheme.typography.bodyMedium, color = color)
        InstallState.WaitingForAndroid -> Text(stringResource(R.string.update_waiting), style = MaterialTheme.typography.bodyMedium, color = color)
        is InstallState.Failed -> Text(install.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

/**
 * "Already downloaded": before a single download, when the history has this video. Lists what was
 * saved (type, when, file, folder); the user downloads again or cancels.
 */
@Composable
internal fun DuplicateDialog(prompt: DuplicatePrompt, onDownloadAgain: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        icon = { Icon(painterResource(R.drawable.ic_history), contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
        title = { Text(stringResource(R.string.duplicate_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(pluralStringResource(R.plurals.duplicate_intro, prompt.previous.size, prompt.previous.size))
                prompt.previous.take(SHOWN_PREVIOUS).forEach { PreviousDownload(it) }
                val more = prompt.previous.size - SHOWN_PREVIOUS
                if (more > 0) {
                    Text(pluralStringResource(R.plurals.duplicate_more, more, more), style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.duplicate_question), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onDownloadAgain) { Text(stringResource(R.string.duplicate_download_again)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val SHOWN_PREVIOUS = 3

@Composable
private fun PreviousDownload(entry: HistoryEntry) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                listOfNotNull(entry.savedSummary, formatDate(entry.timeMillis)).joinToString(" · "),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            entry.savedFiles.forEach { file ->
                Text(
                    "${file.name} - ${file.location}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
