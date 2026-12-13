package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.IconOverride
import dev.omalauncher.apps.IconPack
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.tileFrost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Per-app customization (name + icon override) and Live Tile settings dialog,
 * opened from a home tile's long-press Settings action or the drawer/strip Edit action.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveTileSettingsDialog(
    target: AppEditTarget,
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appKey = target.appKey
    val shortcut = target.shortcut
    val override = runtime.appOverrides[appKey]
    val originalLabel = runtime.originalLabelOf(appKey) ?: shortcut?.label.orEmpty()
    val currentLabel = override?.normalizedLabel ?: runtime.androidApps.labels[appKey] ?: originalLabel
    val mono = LauncherStyle.monochromeIcons
    val icon = if (mono) runtime.androidApps.masks[appKey] else runtime.androidApps.icons[appKey]

    var nameInput by remember(appKey) { mutableStateOf(currentLabel) }
    var pickingDrawable by remember(appKey) { mutableStateOf(false) }
    var pickingPack by remember(appKey) { mutableStateOf(false) }
    var importingImage by remember(appKey) { mutableStateOf(false) }
    var installedPacks by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    LaunchedEffect(Unit) {
        installedPacks = withContext(Dispatchers.IO) { IconPack.installed(context) }
    }

    val pickImage =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                importingImage = true
                scope.launch {
                    runtime.androidApps.importCustomIcon(appKey, uri)
                    importingImage = false
                }
            }
        }

    fun commitName() {
        val trimmed = nameInput.trim()
        val next = if (trimmed.isEmpty() || trimmed == originalLabel) null else trimmed
        runtime.appOverrides.setLabel(appKey, next)
        nameInput = next ?: originalLabel
    }

    fun dismissAndSave() {
        commitName()
        onDismiss()
    }

    if (pickingDrawable) {
        val preferredPack =
            when (val ic = override?.icon) {
                is IconOverride.PackDrawable -> ic.packageName
                is IconOverride.Pack -> ic.packageName
                else -> runtime.androidApps.iconPack
            }
        AppIconPickerOverlay(
            runtime = runtime,
            installedPacks = installedPacks,
            initialPack = preferredPack,
            currentOverride = override?.icon,
            onSelect = { pkg, drawable ->
                runtime.appOverrides.setIcon(appKey, IconOverride.PackDrawable(pkg, drawable))
                pickingDrawable = false
            },
            onDismiss = { pickingDrawable = false },
        )
        return
    }

    BackHandler(onBack = ::dismissAndSave)

    val packTitles = remember(installedPacks) { installedPacks.toMap() }
    val globalPackTitle = runtime.androidApps.iconPack?.let { packTitles[it] ?: it }
    val iconSummary =
        when (val ic = override?.icon) {
            null ->
                if (globalPackTitle != null) {
                    stringResource(R.string.app_custom_icon_follow_pack, globalPackTitle)
                } else {
                    stringResource(R.string.app_custom_icon_follow_global)
                }
            IconOverride.System -> stringResource(R.string.app_custom_icon_system)
            is IconOverride.Pack -> stringResource(R.string.app_custom_icon_pack_value, packTitles[ic.packageName] ?: ic.packageName)
            is IconOverride.PackDrawable ->
                stringResource(
                    R.string.app_custom_icon_drawable_value,
                    packTitles[ic.packageName] ?: ic.packageName,
                    ic.drawable.replace('_', ' '),
                )
            is IconOverride.ImageFile -> stringResource(R.string.app_custom_icon_image_value)
        }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.scrim)
            .focusProperties { canFocus = false }
            .clickable(onClick = ::dismissAndSave)
            .safeDrawingPadding()
            .imePadding()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 270.dp, max = 380.dp)
                .tileFrost(20.dp)
                .frame(2.dp, Palette.accent, Palette.glass, radius = 20.dp)
                .clickable(enabled = false) {}
                .holdsKeys()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .frame(1.dp, Palette.border, Palette.surfaceGlass, radius = 12.dp)
                        .clickable {
                            if (installedPacks.isNotEmpty()) {
                                pickingDrawable = true
                            } else {
                                pickImage.launch(arrayOf("image/*"))
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (icon != null) {
                        Image(
                            bitmap = icon,
                            contentDescription = currentLabel,
                            modifier = Modifier.size(34.dp),
                            colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null,
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(
                        text = currentLabel,
                        style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle =
                        buildList {
                            if (originalLabel.isNotEmpty() && originalLabel != currentLabel) add(originalLabel)
                            if (shortcut != null) add(stringResource(R.string.home_app_size_choice, shortcut.size.first, shortcut.size.second))
                        }.joinToString(" · ")
                    if (subtitle.isNotEmpty()) {
                        BasicText(
                            text = subtitle,
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (override != null && !override.isEmpty) {
                    BracketAction(stringResource(R.string.app_custom_reset), Palette.muted) {
                        runtime.appOverrides.reset(appKey)
                        nameInput = originalLabel
                        pickingPack = false
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(
                    text = stringResource(R.string.app_custom_name),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(LauncherStyle.shape(10.dp))
                            .background(Palette.surfaceGlass)
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (nameInput.isEmpty() && originalLabel.isNotEmpty()) {
                            BasicText(
                                text = originalLabel,
                                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            singleLine = true,
                            textStyle = Mono.copy(fontSize = TextSize.Body),
                            cursorBrush = SolidColor(Palette.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { commitName() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val dirty = nameInput.trim() != currentLabel
                    if (dirty) {
                        ActionChip(
                            text = stringResource(R.string.app_custom_save),
                            accent = true,
                            onClick = ::commitName,
                        )
                    } else if (override?.normalizedLabel != null) {
                        ActionChip(
                            text = stringResource(R.string.app_custom_default),
                            accent = false,
                            onClick = {
                                runtime.appOverrides.setLabel(appKey, null)
                                nameInput = originalLabel
                            },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(
                    text = stringResource(R.string.app_custom_icon),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
                BasicText(
                    text = if (importingImage) stringResource(R.string.app_custom_importing_image) else iconSummary,
                    style = Mono.copy(fontSize = TextSize.Small),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (installedPacks.isNotEmpty()) {
                        ActionChip(
                            text = stringResource(R.string.app_custom_pick_from_pack),
                            accent = override?.icon is IconOverride.PackDrawable,
                            onClick = {
                                pickingPack = false
                                pickingDrawable = true
                            },
                        )
                    }
                    ActionChip(
                        text = stringResource(R.string.app_custom_pick_image),
                        accent = override?.icon is IconOverride.ImageFile,
                        onClick = {
                            pickingPack = false
                            pickImage.launch(arrayOf("image/*"))
                        },
                    )
                    if (target.isApp && installedPacks.isNotEmpty()) {
                        ActionChip(
                            text = stringResource(R.string.app_custom_choose_pack),
                            accent = pickingPack || override?.icon is IconOverride.Pack,
                            onClick = { pickingPack = !pickingPack },
                        )
                    }
                    ActionChip(
                        text = stringResource(R.string.app_custom_system_icon),
                        accent = override?.icon == IconOverride.System,
                        onClick = {
                            pickingPack = false
                            val next = if (override?.icon == IconOverride.System) null else IconOverride.System
                            runtime.appOverrides.setIcon(appKey, next)
                        },
                    )
                    if (override?.icon != null) {
                        ActionChip(
                            text = stringResource(R.string.app_custom_follow_global),
                            accent = false,
                            onClick = {
                                pickingPack = false
                                runtime.appOverrides.setIcon(appKey, null)
                            },
                        )
                    }
                }

                if (pickingPack && installedPacks.isNotEmpty()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .frame(1.dp, Palette.border, Palette.surfaceGlass, radius = 10.dp)
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for ((pkg, title) in installedPacks) {
                            val active = (override?.icon as? IconOverride.Pack)?.packageName == pkg
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(LauncherStyle.shape(8.dp))
                                    .background(if (active) Palette.accent.copy(alpha = 0.16f) else Palette.glass.copy(alpha = 0f))
                                    .clickable {
                                        runtime.appOverrides.setIcon(appKey, IconOverride.Pack(pkg))
                                        pickingPack = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                BasicText(
                                    text = title,
                                    style = Mono.copy(color = if (active) Palette.accent else Palette.foreground, fontSize = TextSize.Small),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (active) {
                                    BasicText("✓", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
                                }
                            }
                        }
                    }
                }
            }

            if (shortcut != null) {
                val prefs = runtime.liveTiles[shortcut.key]
                val feed = runtime.liveTileFeed(shortcut)
                val accessGranted = runtime.notificationAccessGranted

                Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.border))

                if (!accessGranted) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .frame(1.dp, Palette.accent, Palette.surfaceGlass, radius = 10.dp)
                            .clickable {
                                dismissAndSave()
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
}

@Composable
private fun ActionChip(
    text: String,
    accent: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .frame(
                1.dp,
                if (accent) Palette.accent else Palette.border,
                if (accent) Palette.accent.copy(alpha = 0.18f) else Palette.surfaceGlass,
                radius = 8.dp,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        BasicText(
            text = text,
            style = Mono.copy(color = if (accent) Palette.accent else Palette.foreground, fontSize = TextSize.Small),
            maxLines = 1,
        )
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
