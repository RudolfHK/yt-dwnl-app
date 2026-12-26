package io.github.rudolfhk.audiosaver.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.update.BackgroundUpdate

/** What "Install updates automatically" does next with a version that is out. */
enum class AutoInstall {
    /** The switch is off, or there is nothing to install. */
    OFF,

    /** Android 12 and newer: by itself, soon after the app is closed. */
    SOON,

    /** Android 10 and 11: a notification to tap. */
    NOTIFICATION,

    /** It waits for Android's "Install unknown apps". */
    NEEDS_PERMISSION,

    /** Tried once, and it still isn't installed. */
    DID_NOT_WORK,
}

internal fun MainUiState.autoInstall(needsPermission: Boolean, silent: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S): AutoInstall {
    val release = newVersion?.takeIf { autoUpdates && it.apk != null } ?: return AutoInstall.OFF
    return when {
        needsPermission -> AutoInstall.NEEDS_PERMISSION
        BackgroundUpdate.done(release, handled, permitted = true) -> if (silent) AutoInstall.DID_NOT_WORK else AutoInstall.OFF
        silent -> AutoInstall.SOON
        else -> AutoInstall.NOTIFICATION
    }
}

/** Says so, in one line. Nothing when automatic updates are off. */
@Composable
internal fun AutoInstallHint(state: AutoInstall, onAllow: () -> Unit, modifier: Modifier = Modifier) {
    val text = when (state) {
        AutoInstall.OFF -> return
        AutoInstall.SOON -> R.string.auto_install_soon
        AutoInstall.NOTIFICATION -> R.string.auto_install_notification
        AutoInstall.DID_NOT_WORK -> R.string.auto_install_did_not_work
        AutoInstall.NEEDS_PERMISSION -> {
            AllowInstallsRow(onAllow, modifier)
            return
        }
    }
    Text(stringResource(text), modifier, style = MaterialTheme.typography.bodySmall)
}

/** Android 12 and newer install without asking only after the user allowed it once. */
@Composable
internal fun AllowInstallsRow(onAllow: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.settings_auto_install_permission),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAllow) { Text(stringResource(R.string.update_allow)) }
    }
}
