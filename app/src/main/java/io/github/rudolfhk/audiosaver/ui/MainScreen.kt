package io.github.rudolfhk.audiosaver.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.collection.CollectionListing
import io.github.rudolfhk.audiosaver.core.engine.CollectionItem
import io.github.rudolfhk.audiosaver.core.engine.CollectionPage
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.PageToken
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.link.LinkParseResult
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.link.YouTubeLinkParser
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.update.UpdateAdvice
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import io.github.rudolfhk.audiosaver.update.InstallState
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
    state: MainUiState,
    actions: MainActions,
    modifier: Modifier = Modifier,
    /** Opens the side menu (History, Advanced settings, Help, About, the theme). */
    onOpenMenu: () -> Unit = {},
    /** Automatic updates still need Android's "Install unknown apps" (Android 12 and newer). */
    needsInstallPermission: Boolean = false,
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val auto = state.autoInstall(needsInstallPermission)
    val offer = state.advice?.let { advice ->
        // The update card at the top shows how the installation goes.
        val installable = advice.release?.takeIf { it.apk != null && (state.install is InstallState.Idle || state.install is InstallState.Failed) }
        UpdateOffer(
            advice,
            state.autoUpdates,
            auto,
            needsInstallPermission,
            onTurnOn = actions::onTurnOnAutoUpdates,
            onAllow = actions::onAllowInstalls,
            onUpdateNow = installable?.let { release ->
                {
                    actions.onInstallUpdate(release)
                    scope.launch { listState.animateScrollToItem(0) }
                }
            },
        )
    }
    val isCollection = state.target is Target.Collection
    val loadedListing = (state.collection as? CollectionUi.Loaded)?.listing
    // A single video can always be added: it starts now or waits in the queue. Only a running list
    // locks the link, because its progress replaces the song list below.
    val canDownloadSingle = state.target is Target.Single && !state.batchRunning && state.anyFormat && state.trimError == null

    Scaffold(
        modifier = modifier,
        bottomBar = {
            // Pinned, so "Download 25 songs" stays reachable at the bottom of a long mix.
            if (isCollection && loadedListing != null && state.batch == null) {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.navigationBarsPadding()) {
                        if (state.busy) {
                            Text(
                                stringResource(R.string.queue_busy_lists),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().wrapContentWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp),
                            )
                        }
                        Button(
                            onClick = actions::onDownload,
                            enabled = loadedListing.selectedCount > 0 && !state.busy && state.anyFormat,
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrapContentWidth()
                                .widthIn(max = CONTENT_MAX_WIDTH)
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                        ) {
                            Text(
                                stringResource(
                                    when {
                                        state.saveAudio && state.saveVideo -> R.string.download_selected_with_video
                                        state.saveVideo -> R.string.download_selected_video
                                        else -> R.string.download_selected
                                    },
                                    loadedListing.selectedCount,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .wrapContentWidth()
                .widthIn(max = CONTENT_MAX_WIDTH)
                .fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(Modifier.size(36.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    // Just one button here; everything else lives in the side menu.
                    IconButton(onClick = onOpenMenu) {
                        Icon(painterResource(R.drawable.ic_menu), contentDescription = stringResource(R.string.menu_button))
                    }
                }
            }

            val update = state.update
            if (update != null && state.updateSummary != null) {
                item { UpdateCard(update, state.updateSummary, state.install, auto, actions) }
            }

            item {
                OutlinedTextField(
                    value = state.input,
                    onValueChange = actions::onInputChanged,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.link_label)) },
                    placeholder = { Text(stringResource(R.string.link_placeholder)) },
                    singleLine = true,
                    enabled = !state.batchRunning,
                    isError = state.input.isNotBlank() && state.parsed is LinkParseResult.Invalid,
                    supportingText = { ValidationText(state.input, state.parsed, state.alreadySaved) },
                    trailingIcon = {
                        if (state.input.isEmpty()) {
                            TextButton(onClick = { clipboardText(context)?.let(actions::onInputChanged) }, enabled = !state.batchRunning) {
                                Text(stringResource(R.string.paste))
                            }
                        } else {
                            TextButton(onClick = { actions.onInputChanged("") }, enabled = !state.batchRunning) {
                                Text(stringResource(R.string.clear))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (canDownloadSingle) actions.onDownload() }),
                )
            }

            val collectionLink = (state.parsed as? LinkParseResult.Collection)?.ref
            if (collectionLink?.seedVideoId != null) {
                item { ModeChooser(collectionLink.kind.label, state.justThisSong, enabled = !state.batchRunning, onChange = actions::onJustThisSong) }
            }

            // What to save - the same choice for a single video and for every song of a mix/album/playlist.
            // Hidden while a batch's progress or summary is shown: it then can't change anything.
            if (!isCollection || state.batch == null) {
                item {
                    FormatChooser(
                        // Changes apply to what is added next. Queued and running downloads keep theirs.
                        enabled = !state.batchRunning,
                        audioFormat = state.audioFormat,
                        audio = state.saveAudio,
                        video = state.saveVideo,
                        quality = state.videoQuality,
                        onAudio = actions::onSaveAudio,
                        onVideo = actions::onSaveVideo,
                        onQuality = actions::onVideoQuality,
                    )
                }
            }
            if (isCollection) {
                if (state.saveVideo && state.batch == null) {
                    item {
                        Text(
                            stringResource(R.string.collections_video_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                // A single video started before this link was pasted: keep its progress in sight.
                if (state.batch == null && state.download.isActive) {
                    item { StatusCard(state.download, actions, offer) }
                }
                queueItem(state, actions)
                collectionSection(state, actions, offer)
            } else {
                if (state.trimEnabled && state.saveAudio) {
                    item {
                        TrimFields(
                            state.trimStart, state.trimEnd, state.trimError, enabled = !state.batchRunning,
                            onStart = actions::onTrimStart, onEnd = actions::onTrimEnd,
                        )
                    }
                }
                item {
                    val label = when {
                        state.busy -> R.string.add_to_queue
                        state.saveAudio && state.saveVideo -> R.string.download_with_video
                        state.saveVideo -> R.string.download_video
                        else -> R.string.download
                    }
                    Button(onClick = actions::onDownload, enabled = canDownloadSingle, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(label))
                    }
                }
                if (state.batchRunning) {
                    item {
                        Text(stringResource(R.string.queue_batch_running), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    StatusCard(state.download, actions, offer)
                }
                queueItem(state, actions)
            }

            item {
                Spacer(Modifier.height(8.dp))
                PersonalUseBanner()
            }
        }
    }
}

private fun LazyListScope.queueItem(state: MainUiState, actions: MainActions) {
    if (state.waiting.isEmpty()) return
    item { QueueCard(state.waiting, actions::onRemoveFromQueue, actions::onClearQueue) }
}

@Composable
private fun ModeChooser(kindLabel: String, justThisSong: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = !justThisSong,
            onClick = { onChange(false) },
            enabled = enabled,
            label = { Text(stringResource(R.string.whole_collection, kindLabel.lowercase())) },
        )
        FilterChip(
            selected = justThisSong,
            onClick = { onChange(true) },
            enabled = enabled,
            label = { Text(stringResource(R.string.just_this_song)) },
        )
    }
}

@Composable
private fun ValidationText(input: String, parsed: LinkParseResult, alreadySaved: HistoryEntry?) {
    when {
        parsed is LinkParseResult.Valid && alreadySaved != null ->
            Text(
                stringResource(R.string.already_saved, parsed.videoId.value, formatDate(alreadySaved.timeMillis)),
                color = MaterialTheme.colorScheme.tertiary,
            )
        parsed is LinkParseResult.Valid ->
            Text(stringResource(R.string.valid_link, parsed.videoId.value), color = MaterialTheme.colorScheme.primary)
        parsed is LinkParseResult.Collection ->
            Text(stringResource(R.string.valid_collection, parsed.ref.kind.label), color = MaterialTheme.colorScheme.primary)
        input.isNotBlank() && parsed is LinkParseResult.Invalid -> Text(parsed.message)
        else -> Text(stringResource(R.string.link_hint))
    }
}

private fun clipboardText(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
}

/** For previews and the README screenshots. */
internal object NoActions : MainActions {
    override fun onInputChanged(text: String) = Unit
    override fun onDownload() = Unit
    override fun onCancel() = Unit
    override fun onRetry(videoId: VideoId) = Unit
    override fun onPlay(saved: SavedAudio) = Unit
    override fun onShare(saved: SavedAudio) = Unit
    override fun onOpenFolder(saved: SavedAudio) = Unit
    override fun onJustThisSong(value: Boolean) = Unit
    override fun onToggle(videoId: VideoId) = Unit
    override fun onSelectAll(all: Boolean) = Unit
    override fun onLoadMore() = Unit
    override fun onReloadCollection() = Unit
    override fun onRetryFailed() = Unit
    override fun onDismissBatch() = Unit
    override fun onSaveAudio(value: Boolean) = Unit
    override fun onSaveVideo(value: Boolean) = Unit
    override fun onVideoQuality(quality: VideoQuality) = Unit
    override fun onRetryVideo(videoId: VideoId) = Unit
}

private fun previewState(link: String, download: DownloadState = DownloadState.Idle, collection: CollectionUi = CollectionUi.Hidden): MainUiState {
    val parsed = YouTubeLinkParser.parse(link)
    val target = when (parsed) {
        is LinkParseResult.Valid -> Target.Single(parsed.videoId)
        is LinkParseResult.Collection -> Target.Collection(parsed.ref)
        is LinkParseResult.Invalid -> Target.None
    }
    return MainUiState(link, parsed, target, justThisSong = false, download = download, collection = collection, batch = null)
}

@Preview(showBackground = true)
@Composable
private fun PreviewDownloading() {
    val id = VideoId.of("dQw4w9WgXcQ")
    AudioSaverTheme {
        MainScreen(
            previewState("https://youtu.be/dQw4w9WgXcQ", DownloadState.Downloading(id, "Never Gonna Give You Up", 2_400_000, 3_400_000)),
            NoActions,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PreviewFailed() {
    AudioSaverTheme {
        MainScreen(
            previewState(
                "https://youtu.be/aaaaaaaaaaa",
                DownloadState.Failed(VideoId.of("aaaaaaaaaaa"), FailureReason.UNAVAILABLE, "Got error ERROR: \"Video unavailable\""),
            ),
            NoActions,
        )
    }
}

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun PreviewOldExtractor() {
    AudioSaverTheme {
        MainScreen(
            previewState(
                "https://youtu.be/aaaaaaaaaaa",
                DownloadState.Failed(VideoId.of("aaaaaaaaaaa"), FailureReason.EXTRACTOR_BROKEN, "Could not get audio streams"),
            ).copy(advice = UpdateAdvice(release = null, certain = true)),
            NoActions,
        )
    }
}

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun PreviewMix() {
    val link = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RDdQw4w9WgXcQ"
    val ref = (YouTubeLinkParser.parse(link) as LinkParseResult.Collection).ref
    val items = listOf("dQw4w9WgXcQ", "yPYZpwSpKmA", "aaaaaaaaaaa").mapIndexed { i, id ->
        CollectionItem(VideoId.of(id), "Song number ${i + 1}", "Artist $i", 200L + i * 30, available = i != 2)
    }
    val listing = CollectionListing.of(CollectionPage(ref, "Mix - Rick Astley", null, items, null, PageToken(Unit)))
    AudioSaverTheme {
        MainScreen(previewState(link, collection = CollectionUi.Loaded(listing.toggle(VideoId.of("yPYZpwSpKmA")))), NoActions)
    }
}