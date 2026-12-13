package dev.omalauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.tileFrost
import dev.omalauncher.widgets.Shortcut

/**
 * Per-app Live Tile configuration dialog opened from the tile's long-press Settings action.
 */
@Composable
internal fun LiveTileSettingsDialog(
    shortcut: Shortcut,
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val prefs = runtime.liveTiles[shortcut.key]
    val label = runtime.shortcutLabel(shortcut)
    val mono = LauncherStyle.monochromeIcons
    val icon = runtime.shortcutIcon(shortcut, mono)
    val feed = runtime.liveTileFeed(shortcut)
    val accessGranted = runtime.notificationAccessGranted

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.scrim)
            .focusProperties { canFocus = false }
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 260.dp, max = 360.dp)
                .tileFrost(20.dp)
                .frame(2.dp, Palette.accent, Palette.glass, radius = 20.dp)
                .clickable(enabled = false) {}
                .holdsKeys()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) {
                    Image(
                        bitmap = icon,
                        contentDescription = label,
                        modifier = Modifier.size(30.dp),
                        colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(
                        text = label,
                        style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        text = stringResource(R.string.home_app_size_choice, shortcut.size.first, shortcut.size.second),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
            }

            if (!accessGranted) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .frame(1.dp, Palette.accent, Palette.surfaceGlass, radius = 10.dp)
                        .clickable {
                            onDismiss()
                            runtime.openNotificationAccessSettings()
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    BasicText(
                        text = stringResource(R.string.live_tile_need_access),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            ToggleRow(
                title = stringResource(R.string.live_tile_enabled),
                note = stringResource(R.string.live_tile_enabled_note),
                checked = prefs.enabled,
                onToggle = { runtime.liveTiles.update(shortcut.key) { it.copy(enabled = !it.enabled) } },
            )

            if (prefs.enabled) {
                ToggleRow(
                    title = stringResource(R.string.live_tile_privacy),
                    note = stringResource(R.string.live_tile_privacy_note),
                    checked = prefs.privacy,
                    onToggle = { runtime.liveTiles.update(shortcut.key) { it.copy(privacy = !it.privacy) } },
                )

                ToggleRow(
                    title = stringResource(R.string.live_tile_keep_recent),
                    note = stringResource(R.string.live_tile_keep_recent_note),
                    checked = prefs.keepRecent,
                    onToggle = { runtime.liveTiles.update(shortcut.key) { it.copy(keepRecent = !it.keepRecent) } },
                )
            }

            if (feed != null && feed.recent.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable { runtime.clearLiveTileRecent(shortcut) }
                        .padding(vertical = 6.dp),
                ) {
                    BasicText(
                        text = stringResource(R.string.live_tile_clear_recent),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    note: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(text = title, style = Mono.copy(fontSize = TextSize.Body))
            BasicText(text = note, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        Box(
            Modifier
                .frame(1.dp, if (checked) Palette.accent else Palette.border, if (checked) Palette.accent.copy(alpha = 0.18f) else Palette.glass, radius = 8.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            BasicText(
                text = stringResource(if (checked) R.string.live_tile_on else R.string.live_tile_off),
                style = Mono.copy(color = if (checked) Palette.accent else Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
}
