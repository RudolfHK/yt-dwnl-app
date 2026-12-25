package io.github.rudolfhk.audiosaver.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.settings.ThemeMode
import kotlinx.coroutines.launch

/** One destination in the side menu; [selected] marks the screen that is showing now. */
class MenuEntry(
    val label: String,
    @param:DrawableRes val icon: Int,
    val badge: String? = null,
    val selected: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The side menu behind the main screen's menu button. It slides in from the *end* - the side the
 * button is on - which Material's drawer doesn't offer, so the layout direction is mirrored around
 * the drawer and restored for everything inside it (right-to-left languages get it on the left,
 * next to their mirrored button).
 */
@Composable
fun AppDrawer(
    drawerState: DrawerState,
    entries: List<MenuEntry>,
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    footer: String,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    val direction = LocalLayoutDirection.current
    val mirrored = if (direction == LayoutDirection.Ltr) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides mirrored) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            // Swipe to close only: an edge swipe to open would fight Android's back gesture.
            gesturesEnabled = drawerState.isOpen,
            drawerContent = {
                // The sheet itself in the mirrored direction, so its rounded corners face the content.
                ModalDrawerSheet {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        Column(Modifier.fillMaxHeight().padding(vertical = 12.dp)) {
                            Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                AppIcon(Modifier.size(48.dp))
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                    Text(stringResource(R.string.drawer_tagline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                // Closes the menu and leaves the screen behind it as it was.
                                IconButton(onClick = { scope.launch { drawerState.close() } }) {
                                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.drawer_close))
                                }
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                            // Scrolls when the phone is held sideways.
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                entries.forEach { entry ->
                                    NavigationDrawerItem(
                                        label = { Text(entry.label) },
                                        selected = entry.selected,
                                        onClick = {
                                            scope.launch { drawerState.close() }
                                            entry.onClick()
                                        },
                                        icon = { Icon(painterResource(entry.icon), contentDescription = null) },
                                        badge = entry.badge?.let { { Text(it, style = MaterialTheme.typography.labelMedium) } },
                                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                                    )
                                }
                                HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 10.dp))
                                ThemePicker(theme, onTheme, Modifier.padding(horizontal = 24.dp))
                            }
                            Text(
                                footer,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            },
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) { content() }
        }
    }
}

/** System, light or dark, applied right away. The menu stays open to compare. */
@Composable
private fun ThemePicker(selected: ThemeMode, onSelect: (ThemeMode) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.theme_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { i, mode ->
                SegmentedButton(
                    selected = mode == selected,
                    onClick = { onSelect(mode) },
                    shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                    // No check mark: with it, "System" is cut off when the phone uses large text.
                    icon = {},
                ) {
                    Text(
                        stringResource(
                            when (mode) {
                                ThemeMode.SYSTEM -> R.string.theme_system
                                ThemeMode.LIGHT -> R.string.theme_light
                                ThemeMode.DARK -> R.string.theme_dark
                            },
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
