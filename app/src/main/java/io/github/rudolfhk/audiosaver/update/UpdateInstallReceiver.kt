package io.github.rudolfhk.audiosaver.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.rudolfhk.audiosaver.audioSaverApp

/** Android's package installer reports here how the update went (not exported: only it can). */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.audioSaverApp
        if (intent.hasExtra(AppUpdater.EXTRA_AUTOMATIC)) app.autoUpdates.onInstallerResult(intent) else app.updater.onInstallerResult(intent)
    }
}

/** The new version runs (MY_PACKAGE_REPLACED). Starting the app already brought the job back. */
class AppUpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) context.audioSaverApp.autoUpdates.onAppReplaced()
    }
}
