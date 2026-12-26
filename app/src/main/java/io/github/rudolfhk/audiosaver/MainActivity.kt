package io.github.rudolfhk.audiosaver

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.history.allFiles
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.pipeline.WorkQueue
import io.github.rudolfhk.audiosaver.core.update.Release
import io.github.rudolfhk.audiosaver.core.update.UpdateStatus
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import io.github.rudolfhk.audiosaver.media.DeleteResult
import io.github.rudolfhk.audiosaver.media.MediaFiles
import io.github.rudolfhk.audiosaver.settings.ThemeMode
import io.github.rudolfhk.audiosaver.ui.AboutDialog
import io.github.rudolfhk.audiosaver.ui.AppDrawer
import io.github.rudolfhk.audiosaver.ui.AudioSaverTheme
import io.github.rudolfhk.audiosaver.ui.DuplicateDialog
import io.github.rudolfhk.audiosaver.ui.FileActions
import io.github.rudolfhk.audiosaver.ui.GITHUB_URL
import io.github.rudolfhk.audiosaver.ui.HelpDialog
import io.github.rudolfhk.audiosaver.ui.HistoryActions
import io.github.rudolfhk.audiosaver.ui.HistoryScreen
import io.github.rudolfhk.audiosaver.ui.MainActions
import io.github.rudolfhk.audiosaver.ui.MainScreen
import io.github.rudolfhk.audiosaver.ui.MainViewModel
import io.github.rudolfhk.audiosaver.ui.MenuEntry
import io.github.rudolfhk.audiosaver.ui.SettingsScreen
import io.github.rudolfhk.audiosaver.ui.TWO_PANE_MIN_WIDTH
import io.github.rudolfhk.audiosaver.ui.TagReviewDialog
import io.github.rudolfhk.audiosaver.ui.autoInstall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ThemedActivity() {

    private val viewModel: MainViewModel by viewModels {
        viewModelFactory {
            initializer {
                val app = audioSaverApp
                MainViewModel(app.controller, app.formats, app.settings, app.updates, app.updater, app.autoUpdates.handled)
            }
        }
    }
    private var askedForNotifications = false

    /** For "Install updates automatically": Android 12 and newer still wait for "Install unknown apps". */
    private var needsInstallPermission by mutableStateOf(false)

    private val actions = object : MainActions {
        override fun onInputChanged(text: String) = viewModel.onInputChanged(text)
        override fun onDownload() = onDownloadClicked()
        override fun onCancel() = viewModel.cancel()
        override fun onRetry(videoId: VideoId) = announce(viewModel.retry(this@MainActivity, videoId))
        override fun onPlay(saved: SavedAudio) = FileActions.play(this@MainActivity, saved)
        override fun onShare(saved: SavedAudio) = FileActions.share(this@MainActivity, saved)
        override fun onOpenFolder(saved: SavedAudio) = FileActions.openFolder(this@MainActivity, saved)
        override fun onJustThisSong(value: Boolean) = viewModel.setJustThisSong(value)
        override fun onToggle(videoId: VideoId) = viewModel.toggle(videoId)
        override fun onSelectAll(all: Boolean) = viewModel.selectAll(all)
        override fun onLoadMore() = viewModel.loadMore()
        override fun onReloadCollection() = viewModel.reloadCollection()
        override fun onRetryFailed() = viewModel.retryFailed(this@MainActivity)
        override fun onDismissBatch() = viewModel.dismissBatch()
        override fun onSaveAudio(value: Boolean) = viewModel.formats.setAudio(value)
        override fun onSaveVideo(value: Boolean) = viewModel.formats.setVideo(value)
        override fun onVideoQuality(quality: VideoQuality) = viewModel.formats.setQuality(quality)
        override fun onRetryVideo(videoId: VideoId) = announce(viewModel.retryVideo(this@MainActivity, videoId))
        override fun onTrimStart(text: String) = viewModel.setTrimStart(text)
        override fun onTrimEnd(text: String) = viewModel.setTrimEnd(text)
        override fun onOpenUpdate(url: String) = openUrl(url)
        override fun onDismissUpdate(status: UpdateStatus) = viewModel.dismissUpdate(status)
        override fun onInstallUpdate(release: Release) = viewModel.installUpdate(release)
        override fun onCancelInstall() = viewModel.cancelInstall()
        override fun onAllowInstalls() {
            val intent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri())
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this@MainActivity, R.string.update_allow_missing, Toast.LENGTH_LONG).show()
            }
        }
        override fun onTurnOnAutoUpdates() {
            viewModel.turnOnAutoUpdates()
            Toast.makeText(this@MainActivity, R.string.advice_turned_on, Toast.LENGTH_SHORT).show()
        }
        override fun onRemoveFromQueue(videoId: VideoId) {
            viewModel.removeFromQueue(videoId)
        }
        override fun onClearQueue() = viewModel.clearQueue()
    }

    private fun chooseTheme(mode: ThemeMode) {
        val theme = audioSaverApp.theme
        if (mode == theme.mode.value) return
        theme.set(mode)
        // Newer versions restart the screen themselves. What it shows, the open menu too, is kept.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) recreate()
    }

    /** A short note when a download didn't start right away. */
    private fun announce(added: WorkQueue.Added?) {
        val text = when (added) {
            is WorkQueue.Added.Waiting -> getString(R.string.queue_added, added.position)
            WorkQueue.Added.Duplicate -> getString(R.string.queue_duplicate)
            WorkQueue.Added.StartNow, null -> return
        }
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }

    private val historyActions = object : HistoryActions {
        override fun onClose() = Unit // replaced per layout below
        override fun onPlay(saved: SavedAudio) = FileActions.play(this@MainActivity, saved)
        override fun onOpenFolder(saved: SavedAudio) = FileActions.openFolder(this@MainActivity, saved)
        override fun onRetry(entry: HistoryEntry) = announce(viewModel.retryFromHistory(this@MainActivity, entry))
        override fun onClear() = viewModel.clearHistory()
        override fun onDelete(entry: HistoryEntry, withFiles: Boolean) {
            if (withFiles) deleteWithFiles(entry) else viewModel.removeFromHistory(entry)
        }
    }

    /** Android's own "Allow Media Keep to delete?" for files it no longer counts as the app's. */
    private val deleteConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val entry = viewModel.pendingDelete ?: return@registerForActivityResult
        viewModel.pendingDelete = null
        if (result.resultCode == RESULT_OK) {
            // Android 11+ has deleted them now, Android 10 allowed one file. Either way, go again:
            // files Android just deleted must not count as "gone already".
            deleteWithFiles(entry, afterConsent = true)
        } else {
            Toast.makeText(this, R.string.history_delete_declined, Toast.LENGTH_SHORT).show()
        }
    }

    private fun deleteWithFiles(entry: HistoryEntry, afterConsent: Boolean = false) {
        lifecycleScope.launch {
            val uris = entry.allFiles.map { it.uri.toUri() }
            when (val result = withContext(Dispatchers.IO) { MediaFiles.delete(contentResolver, uris) }) {
                is DeleteResult.Done -> {
                    viewModel.removeFromHistory(entry)
                    val gone = if (afterConsent) 0 else result.goneAlready
                    val text = if (gone == 0) getString(R.string.history_deleted)
                    else resources.getQuantityString(R.plurals.history_deleted_gone_already, gone, gone)
                    Toast.makeText(this@MainActivity, text, Toast.LENGTH_SHORT).show()
                }
                is DeleteResult.NeedsConsent -> {
                    viewModel.pendingDelete = entry
                    deleteConsent.launch(IntentSenderRequest.Builder(result.request).build())
                }
                is DeleteResult.Failed ->
                    Toast.makeText(this@MainActivity, getString(R.string.history_delete_failed, result.message), Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Asked once, on the first download. Declining only hides the notification. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { announce(viewModel.startDownload(this)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Android's "Update Media Keep?" screen opens from here, while the app is in front.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                audioSaverApp.updater.confirmation.collect { intent ->
                    if (intent == null) return@collect
                    audioSaverApp.updater.onConfirmationOpened()
                    try {
                        startActivity(intent)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(this@MainActivity, R.string.update_allow_missing, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        setContent {
            val mainState by viewModel.uiState.collectAsStateWithLifecycle()
            val history by viewModel.history.collectAsStateWithLifecycle()
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val pendingReview by viewModel.pendingReview.collectAsStateWithLifecycle()
            val duplicate by viewModel.duplicate.collectAsStateWithLifecycle()
            val theme by audioSaverApp.theme.mode.collectAsStateWithLifecycle()
            val updateCheck by viewModel.updateCheck.collectAsStateWithLifecycle()
            var showHistory by rememberSaveable { mutableStateOf(false) }
            var showSettings by rememberSaveable { mutableStateOf(false) }
            var showHelp by rememberSaveable { mutableStateOf(false) }
            var showAbout by rememberSaveable { mutableStateOf(false) }
            val drawerState = rememberDrawerState(DrawerValue.Closed)
            val scope = rememberCoroutineScope()

            AudioSaverTheme {
                if (showAbout) AboutDialog(viewModel.appVersion, onOpenGitHub = { openUrl(GITHUB_URL) }, onDismiss = { showAbout = false })
                if (showHelp) HelpDialog(onDismiss = { showHelp = false })
                duplicate?.let { prompt ->
                    DuplicateDialog(
                        prompt,
                        onDownloadAgain = {
                            viewModel.dismissDuplicate()
                            proceedWithDownload()
                        },
                        onCancel = viewModel::dismissDuplicate,
                    )
                }
                pendingReview?.let { review ->
                    TagReviewDialog(
                        review.proposal,
                        onSave = { viewModel.answerReview(review, it) },
                        onCancelDownload = { viewModel.answerReview(review, null) },
                    )
                }
                BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    val twoPane = maxWidth >= TWO_PANE_MIN_WIDTH
                    val openMenu = { scope.launch { drawerState.open() }; Unit }
                    // The side menu: everything that used to crowd the header.
                    val onMain = !showSettings && !(showHistory && !twoPane)
                    val entries = buildList {
                        // Back to the main screen from wherever the menu was opened.
                        add(
                            MenuEntry(stringResource(R.string.drawer_download), R.drawable.ic_download, selected = onMain) {
                                showHistory = false
                                showSettings = false
                            },
                        )
                        // On wide screens the history is already shown next to the downloader.
                        if (!twoPane) {
                            add(
                                MenuEntry(
                                    stringResource(R.string.history_title),
                                    R.drawable.ic_history,
                                    history.size.takeIf { it > 0 }?.toString(),
                                    selected = showHistory && !showSettings,
                                ) {
                                    showSettings = false
                                    showHistory = true
                                },
                            )
                        }
                        add(
                            MenuEntry(
                                stringResource(R.string.settings_title),
                                R.drawable.ic_settings,
                                settings.changedCount.takeIf { it > 0 }?.let { stringResource(R.string.drawer_settings_changed, it) },
                                selected = showSettings,
                            ) { showSettings = true },
                        )
                        add(MenuEntry(stringResource(R.string.help_title), R.drawable.ic_help) { showHelp = true })
                        add(MenuEntry(stringResource(R.string.about_menu), R.drawable.ic_info) { showAbout = true })
                    }
                    AppDrawer(drawerState, entries, theme, ::chooseTheme, footer = viewModel.buildDescription) {
                        when {
                            showSettings -> {
                                BackHandler { showSettings = false }
                                SettingsScreen(
                                    settings,
                                    viewModel.buildDescription,
                                    onChange = viewModel::changeSettings,
                                    onReset = viewModel::resetSettings,
                                    onClose = { showSettings = false },
                                    needsInstallPermission = needsInstallPermission,
                                    onAllowInstalls = actions::onAllowInstalls,
                                    check = updateCheck,
                                    newVersion = mainState.newVersion?.tag?.removePrefix("v"),
                                    auto = mainState.autoInstall(needsInstallPermission),
                                    onCheckNow = viewModel::checkNow,
                                )
                            }
                            twoPane -> Row(Modifier.fillMaxSize()) {
                                // Tablets / unfolded phones: the history stays visible next to the downloader.
                                MainScreen(mainState, actions, Modifier.weight(1f), openMenu, needsInstallPermission)
                                VerticalDivider()
                                HistoryScreen(history, historyActions, showBack = false, modifier = Modifier.weight(1f))
                            }
                            showHistory -> {
                                BackHandler { showHistory = false }
                                HistoryScreen(
                                    entries = history,
                                    actions = object : HistoryActions by historyActions {
                                        override fun onClose() { showHistory = false }
                                        override fun onRetry(entry: HistoryEntry) {
                                            showHistory = false
                                            historyActions.onRetry(entry)
                                        }
                                    },
                                )
                            }
                            else -> MainScreen(mainState, actions, onOpenMenu = openMenu, needsInstallPermission = needsInstallPermission)
                        }
                    }
                }
            }
        }
        // Only on a fresh launch: after rotation the ViewModel already holds the text.
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.checkForUpdates()
    }

    override fun onResume() {
        super.onResume()
        // Back from "Install unknown apps": the update goes on if the user allowed it.
        audioSaverApp.updater.onPermissionScreenClosed()
        needsInstallPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !packageManager.canRequestPackageInstalls()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** A link the share sheet passed on (a list, or quick save is off) goes into the field. */
    private fun handleShare(intent: Intent?) {
        ShareActivity.sharedText(intent)?.let(viewModel::onInputChanged)
    }

    /** Download button / keyboard "Go": first the "already downloaded?" check, then the download. */
    private fun onDownloadClicked() {
        if (viewModel.checkBeforeDownload()) proceedWithDownload()
    }

    private fun proceedWithDownload() {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (needsPermission && !askedForNotifications) {
            askedForNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            announce(viewModel.startDownload(this))
        }
    }
}
