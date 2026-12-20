package io.github.rudolfhk.audiosaver.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.rudolfhk.audiosaver.audioSaverApp

/** Android's package installer reports here how the update went (not exported: only it can). */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.audioSaverApp.updater.onInstallerResult(intent)
    }
}
