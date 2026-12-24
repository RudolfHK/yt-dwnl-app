package io.github.rudolfhk.audiosaver.ui

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.history.FileOutcome
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.history.HistorySearch
import io.github.rudolfhk.audiosaver.core.history.HistoryStatus
import io.github.rudolfhk.audiosaver.core.history.allFiles
import io.github.rudolfhk.audiosaver.core.history.savedFiles
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio

interface HistoryActions {
    fun onClose()
    fun onPlay(saved: SavedAudio)
    fun onOpenFolder(saved: SavedAudio)
    fun onRetry(entry: HistoryEntry)
    fun onClear()

    /** Removes the entry; with [withFiles] its saved files are deleted from the phone first. */
    fun onDelete(entry: HistoryEntry, withFiles: Boolean) = Unit
}

private enum class HistoryFilter { ALL, SAVED, FAILED }

/** Every finished download, newest first: what was saved where, and what failed and why. */
@Composable
fun HistoryScreen(
    entries: List<HistoryEntry>,
    actions: HistoryActions,
    modifier: Modifier = Modifier,
    /** False in the tablet layout, where the history is a pane next to the main screen. */
    showBack: Boolean = true,
) {
    var filterName by rememberSaveable { mutableStateOf(HistoryFilter.ALL.name) }
    val filter = HistoryFilter.valueOf(filterName)
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<HistoryEntry?>(null) }
    // The texts to search are prepared once per history, so a keystroke only compares strings.
    val search = remember(entries) { HistorySearch(entries) }
    val found = remember(search, query) { search.find(query) }
    val failedCount = found.count { it.status != HistoryStatus.SAVED }
    val shown = when (filter) {
        HistoryFilter.ALL -> found
        HistoryFilter.SAVED -> found.filter { it.status == HistoryStatus.SAVED }
        // "Partly saved" belongs here: something the user asked for is missing.
        HistoryFilter.FAILED -> found.filter { it.status != HistoryStatus.SAVED }
    }

    deleting?.let { entry ->
        DeleteEntryDialog(
            entry,
            onConfirm = { withFiles ->
                deleting = null
                actions.onDelete(entry, withFiles)
            },
            onDismiss = { deleting = null },
        )
    }

    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.history_clear_title),
            text = pluralStringResource(R.plurals.history_clear_text, entries.size, entries.size),
            confirmLabel = stringResource(R.string.history_clear_confirm),
            onConfirm = { confirmClear = false; actions.onClear() },
            onDismiss = { confirmClear = false },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            ScreenTopBar(
                title = stringResource(R.string.history_title),
                onBack = if (showBack) actions::onClose else null,
                action = if (entries.isNotEmpty()) {
                    TopBarAction(stringResource(R.string.history_clear), R.drawable.ic_delete) { confirmClear = true }
                } else {
                    null
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).wrapContentWidth().widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (entries.isNotEmpty()) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.history_search)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) TextButton(onClick = { query = "" }) { Text(stringResource(R.string.clear)) }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter == HistoryFilter.ALL, { filterName = HistoryFilter.ALL.name }, label = { Text(stringResource(R.string.history_all, found.size)) })
                    FilterChip(
                        filter == HistoryFilter.SAVED,
                        { filterName = HistoryFilter.SAVED.name },
                        label = { Text(stringResource(R.string.history_saved, found.size - failedCount)) },
                    )
                    FilterChip(filter == HistoryFilter.FAILED, { filterName = HistoryFilter.FAILED.name }, label = { Text(stringResource(R.string.history_failed, failedCount)) })
                }
            }
            if (shown.isEmpty()) {
                item {
                    Text(
                        when {
                            entries.isEmpty() -> stringResource(R.string.history_empty)
                            found.isEmpty() -> stringResource(R.string.history_search_none, query.trim())
                            else -> stringResource(R.string.history_empty_filter)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(shown, key = { "${it.timeMillis}-${it.videoId}-${it.collection}" }) { HistoryRow(it, actions) { deleting = it } }
            item {
                Text(stringResource(R.string.history_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryRow(entry: HistoryEntry, actions: HistoryActions, onDelete: () -> Unit) {
    val first = entry.savedFiles.firstOrNull()
    val playLabel = stringResource(R.string.play)
    // Tap a saved entry to play it; the folder and the delete button stay on the card.
    Card(
        Modifier
            .fillMaxWidth()
            .then(if (first != null) Modifier.clickable(onClickLabel = playLabel) { actions.onPlay(first.toSavedAudio()) } else Modifier),
    ) {
        Column(Modifier.padding(start = 14.dp, top = 6.dp, end = 4.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(top = 8.dp),
                )
                IconButton(onClick = onDelete) {
                    Icon(painterResource(R.drawable.ic_delete), contentDescription = stringResource(R.string.history_remove))
                }
            }
            Column(Modifier.padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    listOfNotNull(entry.artist, entry.collection, formatDate(entry.timeMillis)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                entry.audio?.let { OutcomeLine(stringResource(R.string.format_audio_short), it, entry.videoId) }
                entry.video?.let { OutcomeLine(stringResource(R.string.format_video_short), it, entry.videoId) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    first?.let {
                        OutlinedButton(onClick = { actions.onPlay(it.toSavedAudio()) }) { Text(playLabel) }
                        OutlinedButton(onClick = { actions.onOpenFolder(it.toSavedAudio()) }) { Text(stringResource(R.string.open_folder)) }
                    }
                    if (entry.status != HistoryStatus.SAVED) {
                        OutlinedButton(onClick = { actions.onRetry(entry) }) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
        }
    }
}

/** "Remove from the history?", with the choice to delete the saved files from the phone too. */
@Composable
private fun DeleteEntryDialog(entry: HistoryEntry, onConfirm: (withFiles: Boolean) -> Unit, onDismiss: () -> Unit) {
    val files = entry.allFiles
    var withFiles by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
        title = { Text(stringResource(R.string.history_remove_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (files.isEmpty()) {
                    Text(stringResource(R.string.history_remove_no_files))
                } else {
                    Row(
                        Modifier.fillMaxWidth().toggleable(withFiles, role = Role.Checkbox) { withFiles = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = withFiles, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(pluralStringResource(R.plurals.history_remove_files, files.size, files.size))
                            Text(
                                files.joinToString("\n") { it.name },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!withFiles) Text(stringResource(R.string.history_remove_keeps_files), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(withFiles) }) {
                Text(
                    stringResource(if (withFiles) R.string.history_delete_confirm else R.string.history_remove_confirm),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun OutcomeLine(label: String, outcome: FileOutcome, videoId: String) {
    val saved = outcome.saved
    if (saved != null) {
        Text(
            "✓ $label · " + listOfNotNull(saved.quality, saved.name, saved.location, formatBytes(saved.sizeBytes)).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )
    } else {
        // What went wrong in plain words and what to do; the stored original message on tap.
        FailureLine(label, outcome.reason ?: FailureReason.UNKNOWN, outcome.failureDetail.orEmpty(), videoId = videoId)
    }
}

/** "12 Nov" (or "Nov 12") - the date only, short, in the phone's language. */
@Composable
internal fun formatShortDate(timeMillis: Long): String {
    val context = LocalContext.current
    return DateUtils.formatDateTime(context, timeMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
}

/** "14:03", "Yesterday", "3 Nov" - in the phone's language and 12/24 h setting. */
@Composable
internal fun formatDate(timeMillis: Long): String {
    val context = LocalContext.current
    return DateUtils.getRelativeDateTimeString(context, timeMillis, DateUtils.MINUTE_IN_MILLIS, DateUtils.WEEK_IN_MILLIS, 0).toString()
}

@Preview(showBackground = true, heightDp = 700)
@Composable
private fun PreviewHistory() {
    val now = System.currentTimeMillis()
    val saved = io.github.rudolfhk.audiosaver.core.history.SavedFile("Blender - Big Buck Bunny.m4a", "Music/MediaKeep", "content://x", "audio/mp4", 3_400_000)
    val entries = listOf(
        HistoryEntry(now - 60_000, "aqz-KE-bpKQ", "Big Buck Bunny", "Blender", audio = FileOutcome(saved = saved)),
        HistoryEntry(
            now - 3_600_000, "aqz-KE-bpKQ", "Big Buck Bunny", "Blender",
            audio = FileOutcome(saved = saved), video = FileOutcome.failed(FailureReason.STORAGE, "Not enough free space"), videoQuality = "P720",
        ),
        HistoryEntry(now - 86_400_000, "aaaaaaaaaaa", "Video aaaaaaaaaaa", audio = FileOutcome.failed(FailureReason.UNAVAILABLE, "Video unavailable")),
    )
    AudioSaverTheme {
        HistoryScreen(entries, object : HistoryActions {
            override fun onClose() = Unit
            override fun onPlay(saved: SavedAudio) = Unit
            override fun onOpenFolder(saved: SavedAudio) = Unit
            override fun onRetry(entry: HistoryEntry) = Unit
            override fun onClear() = Unit
        })
    }
}
