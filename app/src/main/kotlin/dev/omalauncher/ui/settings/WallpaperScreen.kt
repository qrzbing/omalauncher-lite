package dev.omalauncher.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.ChromeSourceConfig
import dev.omalauncher.theme.SystemWallpaperSync
import dev.omalauncher.theme.WallpaperConfig
import dev.omalauncher.theme.WallpaperIO
import dev.omalauncher.theme.WallpaperStrategy
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.decodeSampled
import dev.omalauncher.ui.frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WallpaperScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onEdit: (String) -> Unit,
) {
    val rotator = runtime.wallpapers
    val cfg = rotator.config
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var addUrlOpen by remember { mutableStateOf(false) }

    val pickFolder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) rotator.addLocalFolder(uri)
        }

    OverlayPanel(stringResource(R.string.wallpaper_auto_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            CurrentWallpaperCard(
                file = runtime.themes.background,
                source = rotator.active?.source,
                title = rotator.active?.title,
                attribution = rotator.active?.attribution,
                rotating = rotator.rotating,
                error = rotator.lastError,
                canRotate = cfg.sources.isNotEmpty(),
                onRotate = { scope.launch { rotator.rotateNow(manual = true) } },
            )

            SectionHeading(R.string.wallpaper_section_schedule)
            SegmentRow(
                label = R.string.wallpaper_auto_rotate,
                options = listOf(stringResource(R.string.style_on), stringResource(R.string.style_off)),
                selected = if (cfg.enabled) 0 else 1,
            ) { i -> rotator.update { it.copy(enabled = i == 0) } }

            val intervals = WallpaperConfig.INTERVAL_PRESETS
            val intervalLabels =
                listOf(
                    stringResource(R.string.wallpaper_interval_30m),
                    stringResource(R.string.wallpaper_interval_1h),
                    stringResource(R.string.wallpaper_interval_6h),
                    stringResource(R.string.wallpaper_interval_1d),
                )
            SegmentRow(
                label = R.string.wallpaper_interval,
                options = intervalLabels,
                selected = intervals.indexOf(cfg.intervalMinutes),
                custom = "${cfg.intervalMinutes}m",
            ) { i -> rotator.update { it.copy(intervalMinutes = intervals[i]) } }

            SegmentRow(
                label = R.string.wallpaper_strategy,
                options =
                    listOf(
                        stringResource(R.string.wallpaper_strategy_weighted),
                        stringResource(R.string.wallpaper_strategy_round_robin),
                    ),
                selected = if (cfg.strategy == WallpaperStrategy.WeightedRandom) 0 else 1,
            ) { i ->
                val next = if (i == 0) WallpaperStrategy.WeightedRandom else WallpaperStrategy.RoundRobin
                rotator.update { it.copy(strategy = next) }
            }

            SegmentRow(
                label = R.string.wallpaper_wifi_only,
                options = listOf(stringResource(R.string.style_on), stringResource(R.string.style_off)),
                selected = if (cfg.wifiOnly) 0 else 1,
            ) { i -> rotator.update { it.copy(wifiOnly = i == 0) } }

            val syncModes = listOf(SystemWallpaperSync.Off, SystemWallpaperSync.Lock, SystemWallpaperSync.Both)
            SegmentRow(
                label = R.string.wallpaper_system_sync,
                options =
                    listOf(
                        stringResource(R.string.style_off),
                        stringResource(R.string.wallpaper_sync_lock),
                        stringResource(R.string.wallpaper_sync_both),
                    ),
                selected = syncModes.indexOf(cfg.systemSync),
            ) { i -> rotator.update { it.copy(systemSync = syncModes[i]) } }

            BasicText(
                stringResource(R.string.wallpaper_system_sync_hint),
                Modifier.padding(top = 2.dp, bottom = 6.dp),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !runtime.themes.liveWallpaperActive) {
                        runCatching { context.startActivity(runtime.themes.liveWallpaperIntent()) }
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (runtime.themes.liveWallpaperActive) {
                    BasicText(stringResource(R.string.style_wallpaper_active), style = Mono.copy(color = Palette.green, fontSize = TextSize.Small))
                } else {
                    BasicText("[ ${stringResource(R.string.style_wallpaper_use)} ]", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
                }
            }

            SectionHeading(R.string.wallpaper_section_sources)
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (src in WallpaperConfig.ALL_SOURCES) {
                    SourceChip(
                        label = sourceLabel(src),
                        selected = cfg.hasSource(src),
                        onClick = { rotator.update { it.toggleSource(src) } },
                    )
                }
            }

            if (cfg.hasSource(WallpaperConfig.SOURCE_CHROME)) {
                SectionHeading(R.string.wallpaper_chrome_collections)
                val presets =
                    remember(rotator.chromeCollections) {
                        val map = LinkedHashMap<String, String>()
                        map["city_for_NTP"] = "city"
                        map["underwater"] = "underwater"
                        map["satellite_for_NTP"] = "satellite"
                        map["landscape_for_NTP"] = "landscape"
                        for (c in rotator.chromeCollections) map[c.id] = c.name
                        map.entries.toList()
                    }
                val isAll = "all" in cfg.chrome.collections
                FlowRow(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SourceChip(
                        label = stringResource(R.string.wallpaper_chrome_all),
                        selected = isAll,
                        onClick = {
                            rotator.update { c ->
                                val next = if (isAll) ChromeSourceConfig.DEFAULT_COLLECTIONS else listOf("all")
                                c.copy(chrome = c.chrome.copy(collections = next))
                            }
                        },
                    )
                    for ((id, fallbackName) in presets) {
                        val selected = !isAll && id in cfg.chrome.collections
                        SourceChip(
                            label = chromeCollectionLabel(id, fallbackName),
                            selected = selected,
                            onClick = {
                                rotator.update { c ->
                                    val base = if ("all" in c.chrome.collections) emptyList() else c.chrome.collections
                                    val next =
                                        if (id in base) {
                                            base.filter { it != id }.ifEmpty { listOf(id) }
                                        } else {
                                            base + id
                                        }
                                    c.copy(chrome = c.chrome.copy(collections = next))
                                }
                            },
                        )
                    }
                }
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BracketAction(
                        label = stringResource(if (rotator.loadingCollections) R.string.wallpaper_loading else R.string.wallpaper_chrome_load_more),
                        color = if (rotator.loadingCollections) Palette.muted else Palette.accent,
                    ) { if (!rotator.loadingCollections) scope.launch { rotator.refreshChromeCollections() } }
                }
            }

            SectionHeading(R.string.wallpaper_local_folders)
            if (cfg.local.folders.isEmpty()) {
                BasicText(
                    stringResource(R.string.wallpaper_local_empty),
                    Modifier.padding(vertical = 4.dp),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            } else {
                for (uri in cfg.local.folders) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            WallpaperIO.folderDisplayName(uri),
                            Modifier.weight(1f).padding(end = 8.dp),
                            style = Mono.copy(fontSize = TextSize.Small),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BracketAction(stringResource(R.string.style_remove), Palette.red) { rotator.removeLocalFolder(uri) }
                    }
                }
            }
            Row(Modifier.padding(top = 4.dp)) {
                BracketAction(stringResource(R.string.wallpaper_add_folder), Palette.accent) { pickFolder.launch(null) }
            }

            SectionHeading(R.string.wallpaper_custom_urls)
            if (cfg.custom.urls.isEmpty()) {
                BasicText(
                    stringResource(R.string.wallpaper_custom_empty),
                    Modifier.padding(vertical = 4.dp),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            } else {
                for (url in cfg.custom.urls) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(
                            url,
                            Modifier.weight(1f).padding(end = 8.dp),
                            style = Mono.copy(fontSize = TextSize.Small),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BracketAction(stringResource(R.string.style_remove), Palette.red) { rotator.removeCustomUrl(url) }
                    }
                }
            }
            Row(Modifier.padding(top = 4.dp)) {
                BracketAction(stringResource(R.string.wallpaper_add_url), Palette.accent) { addUrlOpen = true }
            }

            if (rotator.errors.isNotEmpty()) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (err in rotator.errors) {
                        BasicText(err, style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
                    }
                }
            }

            BasicText(
                stringResource(R.string.style_more_settings, rotator.configFile.absolutePath),
                Modifier.padding(top = 20.dp).clickable { onEdit(rotator.configFile.absolutePath) },
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }

        if (addUrlOpen) {
            TextDialog(
                title = stringResource(R.string.wallpaper_add_url),
                initial = "",
                confirm = stringResource(R.string.wallpaper_add_confirm),
                hint = DEFAULT_CUSTOM_URL_HINT,
                onDismiss = { addUrlOpen = false },
            ) { entered ->
                addUrlOpen = false
                rotator.addCustomUrl(entered)
            }
        }
    }
}

@Composable
private fun CurrentWallpaperCard(
    file: File?,
    source: String?,
    title: String?,
    attribution: String?,
    rotating: Boolean,
    error: String?,
    canRotate: Boolean,
    onRotate: () -> Unit,
) {
    val preview by produceState<ImageBitmap?>(null, file) {
        value = file?.let { withContext(Dispatchers.IO) { decodeSampled(it, 480, 0)?.asImageBitmap() } }
    }
    Row(
        Modifier.fillMaxWidth().card().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(84.dp)
                .aspectRatio(9f / 16f)
                .frame(1.dp, Palette.border, Palette.background, radius = 8.dp),
        ) {
            preview?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val header =
                if (!source.isNullOrBlank()) {
                    listOfNotNull(sourceLabel(source), title?.takeIf { it.isNotBlank() && it != source }).joinToString(" · ")
                } else {
                    stringResource(R.string.wallpaper_current_manual)
                }
            BasicText(header, style = Mono, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!attribution.isNullOrBlank()) {
                BasicText(attribution, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!error.isNullOrBlank()) {
                BasicText(error, style = Mono.copy(color = Palette.red, fontSize = TextSize.Small), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 4.dp)) {
                val active = !rotating && canRotate
                BracketAction(
                    label = stringResource(if (rotating) R.string.wallpaper_changing else R.string.wallpaper_next_now),
                    color = if (active) Palette.accent else Palette.muted,
                ) { if (active) onRotate() }
            }
        }
    }
}

@Composable
private fun SectionHeading(
    @StringRes title: Int,
) {
    SectionLabel(stringResource(title), Modifier.padding(top = 18.dp, bottom = 6.dp))
}

@Composable
private fun SegmentRow(
    @StringRes label: Int,
    options: List<String>,
    selected: Int,
    custom: String? = null,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(label), Modifier.weight(1f).padding(end = 12.dp), style = Mono)
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Row(Modifier.frame(1.dp, Palette.border, radius = 12.dp)) {
                options.forEachIndexed { i, option ->
                    val active = i == selected
                    BasicText(
                        option,
                        Modifier
                            .background(if (active) Palette.accent else Color.Transparent)
                            .clickable { onSelect(i) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        style = Mono.copy(color = if (active) Palette.background else Palette.foreground),
                        softWrap = false,
                    )
                }
            }
        }
    }
    if (selected < 0 && custom != null) {
        BasicText(
            stringResource(R.string.style_custom, custom),
            Modifier.padding(bottom = 4.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
    }
}

@Composable
private fun SourceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    BasicText(
        label,
        Modifier
            .frame(1.dp, if (selected) Palette.accent else Palette.border, if (selected) Palette.accent else Palette.surface, radius = 12.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        style = Mono.copy(color = if (selected) Palette.background else Palette.foreground, fontSize = TextSize.Small),
        softWrap = false,
    )
}

@Composable
internal fun wallpaperSummary(cfg: WallpaperConfig): String {
    if (!cfg.enabled) return stringResource(R.string.style_off)
    val interval =
        when (cfg.intervalMinutes) {
            30 -> stringResource(R.string.wallpaper_interval_30m)
            60 -> stringResource(R.string.wallpaper_interval_1h)
            360 -> stringResource(R.string.wallpaper_interval_6h)
            1440 -> stringResource(R.string.wallpaper_interval_1d)
            else -> "${cfg.intervalMinutes}m"
        }
    val names = cfg.sources.map { sourceLabel(it) }.joinToString(", ")
    return if (names.isEmpty()) interval else "$interval · $names"
}

@Composable
private fun sourceLabel(source: String): String =
    when (source) {
        WallpaperConfig.SOURCE_BING -> stringResource(R.string.wallpaper_source_bing)
        WallpaperConfig.SOURCE_CHROME -> stringResource(R.string.wallpaper_source_chrome)
        WallpaperConfig.SOURCE_EARTHVIEW -> stringResource(R.string.wallpaper_source_earthview)
        WallpaperConfig.SOURCE_LOCAL -> stringResource(R.string.wallpaper_source_local)
        WallpaperConfig.SOURCE_CUSTOM -> stringResource(R.string.wallpaper_source_custom)
        WallpaperConfig.SOURCE_THEME -> stringResource(R.string.wallpaper_source_theme)
        else -> source
    }

@Composable
private fun chromeCollectionLabel(
    id: String,
    fallback: String,
): String =
    when (id) {
        "city_for_NTP" -> stringResource(R.string.wallpaper_chrome_city)
        "underwater" -> stringResource(R.string.wallpaper_chrome_underwater)
        "satellite_for_NTP" -> stringResource(R.string.wallpaper_chrome_satellite)
        "landscape_for_NTP" -> stringResource(R.string.wallpaper_chrome_landscape)
        else -> fallback
    }

private const val DEFAULT_CUSTOM_URL_HINT = "https://bing.biturl.top/?resolution=UHD&format=image&index=random&mkt=random"
