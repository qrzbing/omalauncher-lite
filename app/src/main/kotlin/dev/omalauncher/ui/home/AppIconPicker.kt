package dev.omalauncher.ui.home

import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.IconOverride
import dev.omalauncher.apps.IconPack
import dev.omalauncher.ui.ClearTextButton
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-screen searchable icon browser for installed icon packs (e.g. Arcticons, Lawnicons).
 * Renders drawables lazily into a bounded LRU cache so packs with 10,000+ icons scroll smoothly.
 */
@Composable
internal fun AppIconPickerOverlay(
    runtime: Runtime,
    installedPacks: List<Pair<String, String>>,
    initialPack: String?,
    currentOverride: IconOverride?,
    onSelect: (packageName: String, drawableName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val defaultPack =
        remember(installedPacks, initialPack) {
            initialPack?.takeIf { pkg -> installedPacks.any { it.first == pkg } }
                ?: installedPacks.firstOrNull()?.first
        }
    var selectedPackPkg by remember(defaultPack) { mutableStateOf(defaultPack) }
    var query by remember { mutableStateOf("") }
    val mono = LauncherStyle.monochromeIcons
    val iconSizePx = with(LocalDensity.current) { 44.dp.roundToPx().coerceAtLeast(48) }
    val previewCache = remember { LruCache<String, Pair<ImageBitmap, ImageBitmap>>(240) }

    val loadedPack by produceState<Pair<IconPack, List<String>>?>(null, selectedPackPkg) {
        value = null
        val pkg = selectedPackPkg ?: return@produceState
        val pack = runtime.androidApps.loadIconPack(pkg) ?: return@produceState
        val names = withContext(Dispatchers.IO) { pack.allDrawables() }
        value = pack to names
    }

    val filtered =
        remember(loadedPack, query) {
            val all = loadedPack?.second ?: emptyList()
            IconPack.filterDrawableNames(all, query)
        }

    OverlayPanel(
        title = stringResource(R.string.app_custom_pick_icon_title),
        onDismiss = onDismiss,
        onBack = onDismiss,
    ) {
        if (installedPacks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BasicText(
                    text = stringResource(R.string.app_custom_no_packs),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body),
                )
            }
            return@OverlayPanel
        }

        if (installedPacks.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((pkg, title) in installedPacks) {
                    val active = pkg == selectedPackPkg
                    Box(
                        Modifier
                            .frame(
                                1.dp,
                                if (active) Palette.accent else Palette.border,
                                if (active) Palette.accent.copy(alpha = 0.18f) else Palette.surfaceGlass,
                                radius = 10.dp,
                            )
                            .clickable { selectedPackPkg = pkg }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        BasicText(
                            text = title,
                            style = Mono.copy(color = if (active) Palette.accent else Palette.foreground, fontSize = TextSize.Small),
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(LauncherStyle.shape(12.dp))
                .background(Palette.surfaceGlass)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    BasicText(
                        text = stringResource(R.string.app_custom_search_icons_hint),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body),
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = Mono.copy(fontSize = TextSize.Body),
                    cursorBrush = SolidColor(Palette.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                ClearTextButton { query = "" }
            }
        }

        Spacer(Modifier.height(8.dp))

        val loaded = loadedPack
        if (loaded == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BasicText(
                    text = stringResource(R.string.app_custom_loading_icons),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        } else if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BasicText(
                    text = stringResource(R.string.app_custom_no_matching_icons),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        } else {
            val (pack, _) = loaded
            BasicText(
                text = stringResource(R.string.app_custom_icon_count, filtered.size),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            Spacer(Modifier.height(8.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 76.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { "${pack.packageName}/$it" }) { drawableName ->
                    val selected =
                        currentOverride is IconOverride.PackDrawable &&
                            currentOverride.packageName == pack.packageName &&
                            currentOverride.drawable == drawableName
                    PackDrawableCell(
                        runtime = runtime,
                        pack = pack,
                        drawableName = drawableName,
                        mono = mono,
                        sizePx = iconSizePx,
                        selected = selected,
                        cache = previewCache,
                        onClick = { onSelect(pack.packageName, drawableName) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PackDrawableCell(
    runtime: Runtime,
    pack: IconPack,
    drawableName: String,
    mono: Boolean,
    sizePx: Int,
    selected: Boolean,
    cache: LruCache<String, Pair<ImageBitmap, ImageBitmap>>,
    onClick: () -> Unit,
) {
    val cacheKey = "${pack.packageName}/$drawableName"
    val pair by produceState(cache.get(cacheKey), cacheKey) {
        if (value == null) {
            val rendered = runtime.androidApps.renderPackDrawable(pack, drawableName, sizePx)
            if (rendered != null) {
                cache.put(cacheKey, rendered)
                value = rendered
            }
        }
    }
    val bmp = if (mono) pair?.second else pair?.first
    val display = remember(drawableName) { drawableName.replace('_', ' ') }

    Column(
        Modifier
            .fillMaxWidth()
            .frame(
                if (selected) 2.dp else 1.dp,
                if (selected) Palette.accent else Palette.border,
                if (selected) Palette.accent.copy(alpha = 0.16f) else Palette.surfaceGlass,
                radius = 12.dp,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = display,
                    modifier = Modifier.size(36.dp),
                    colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null,
                )
            }
        }
        BasicText(
            text = display,
            style = Mono.copy(color = if (selected) Palette.accent else Palette.muted, fontSize = TextSize.Small, textAlign = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
