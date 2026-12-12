package dev.omalauncher.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.omalauncher.apps.IconPack
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.theme.OmarchyTheme
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.ThemeDirs
import dev.omalauncher.theme.ThemeDownload
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.WidgetEngine
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Corners
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.TextAlignEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.PanelPadding
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.bleed
import dev.omalauncher.ui.decodeSampled
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.hexColor
import dev.omalauncher.ui.home.IconBadge
import dev.omalauncher.ui.home.TileLabel
import dev.omalauncher.ui.home.familiarApps
import dev.omalauncher.ui.home.icons
import dev.omalauncher.ui.home.initials
import dev.omalauncher.ui.home.showsLabel
import dev.omalauncher.ui.home.tileFrame
import dev.omalauncher.ui.home.tileIconSize
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.ui.menuLongPresses
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.tile

@Composable
fun StyleScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onBrowse: () -> Unit,
    onWallpaper: () -> Unit,
    onEdit: (String) -> Unit,
) {
    val context = LocalContext.current
    val configFile = File(LauncherData.styleDir(context), StyleStore.FILE)
    val store = runtime.themes
    val scope = rememberCoroutineScope()
    RescanThemes(store)
    var installOpen by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<OmarchyTheme?>(null) }
    OverlayPanel(stringResource(R.string.style_title), onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ThemeSection(
                store,
                onBrowse = onBrowse,
                onInstall = {
                    store.clearInstallError()
                    installOpen = true
                },
                onRemove = { removing = it },
            )
            store.current?.let { BackgroundSection(store, runtime.wallpapers, it, onWallpaper) }
            Heading(R.string.style_home_screen)
            val style = runtime.style
            Flag(R.string.style_icons, R.string.style_monochrome, R.string.style_colored, style, Style.MONOCHROME_ICONS)
            IconPackOption(style)
            Flag(R.string.style_home_apps, R.string.style_boxed, R.string.style_icon_only, style, Style.APP_TILES)
            Flag(R.string.style_recent_apps, R.string.style_shown, R.string.style_hidden, style, Style.RECENT_APPS)
            if (style.style[Style.RECENT_APPS]) BarFileOption(runtime, onEdit, STRIP_TEXTS)
            Flag(R.string.style_prompt_bar, R.string.style_shown, R.string.style_hidden, style, Style.PROMPT_BAR)
            Flag(R.string.style_empty_page_left, R.string.style_shown, R.string.style_hidden, style, Style.EMPTY_PAGE_LEFT)
            Flag(R.string.style_empty_page_right, R.string.style_shown, R.string.style_hidden, style, Style.EMPTY_PAGE_RIGHT)
            Flag(R.string.style_vertical_scroll, R.string.style_on, R.string.style_off, style, Style.VERTICAL_SCROLL)
            Flag(R.string.style_parallax, R.string.style_on, R.string.style_off, style, Style.PARALLAX)
            Flag(R.string.style_app_animation, R.string.style_on, R.string.style_off, style, Style.APP_ANIMATION)
            CountOption(R.string.style_columns, Style.COLUMNS, style)
            Flag(R.string.style_pages, R.string.style_pages_one, R.string.style_pages_auto, style, Style.FORCE_SINGLE_PAGE)
            Flag(R.string.style_cover_screen, R.string.style_cover_upright, R.string.style_cover_turned, style, Style.COVER_SCREEN)
            Flag(R.string.style_unfolded, R.string.style_unfolded_own, R.string.style_unfolded_pages, style, Style.UNFOLDED_LAYOUT)
            if (style.style[Style.UNFOLDED_LAYOUT]) CountOption(R.string.style_unfolded_columns, Style.UNFOLDED_COLUMNS, style)
            NumberOption(R.string.style_corners, Corners.entries.map { it.label to it.scale.toDouble() }, Style.CORNER_SCALE, style)
            HomePreview(runtime)
            Heading(R.string.style_widgets)
            Stepper(R.string.style_gaps_in, style, Style.GAPS_IN)
            Stepper(R.string.style_gaps_out, style, Style.GAPS_OUT)
            Stepper(R.string.style_border_width, style, Style.TILE_BORDER_WIDTH)
            NumberSlider(R.string.style_opacity, style, Style.TILE_OPACITY)
            Flag(R.string.style_frosted_glass, R.string.style_on, R.string.style_off, style, Style.TILE_FROST)
            WidgetPreview()
            Heading(R.string.style_screens)
            Stepper(R.string.style_gaps_out, style, Style.SCREEN_GAPS_OUT)
            Stepper(R.string.style_border_width, style, Style.SCREEN_BORDER_WIDTH)
            Heading(R.string.style_system_bars)
            Flag(R.string.style_status_bar, R.string.style_shown, R.string.style_hidden, style, Style.STATUS_BAR_SHOWN)
            Flag(R.string.style_bars_background, R.string.style_shown, R.string.style_hidden, style, Style.STATUS_BAR.framed, Style.NAVIGATION_BAR.framed)
            Stepper(R.string.style_border_width, style, Style.STATUS_BAR.borderWidth, Style.NAVIGATION_BAR.borderWidth)
            BasicText(
                stringResource(R.string.style_more_settings, configFile.absolutePath),
                Modifier.padding(top = 20.dp).clickable { onEdit(configFile.absolutePath) },
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
        if (installOpen) {
            TextDialog(
                stringResource(R.string.style_install_theme),
                "",
                stringResource(R.string.style_install),
                hint = stringResource(R.string.style_install_hint),
                onDismiss = { installOpen = false },
            ) { url ->
                installOpen = false
                scope.launch { store.install(url) }
            }
        }
        removing?.let { theme ->
            val builtIn = theme.dirs.size > 1
            ConfirmDialog(
                stringResource(R.string.style_remove_theme_title, theme.title.lowercase()),
                stringResource(if (builtIn) R.string.style_remove_theme_builtin else R.string.style_remove_deleted),
                stringResource(R.string.style_remove),
                onDismiss = { removing = null },
            ) {
                removing = null
                scope.launch { store.remove(theme) }
            }
        }
    }
}

private class BarTexts(
    val file: String,
    val stockFile: String,
    @StringRes val label: Int,
    @StringRes val removed: Int,
    @StringRes val stock: Int,
    @StringRes val edited: Int,
    @StringRes val backToStock: Int,
    @StringRes val gone: Int,
    @StringRes val restoreTitle: Int,
    @StringRes val restoreMessage: Int,
)

private val STRIP_TEXTS =
    BarTexts(
        WidgetEngine.STRIP,
        WidgetEngine.STOCK_STRIP,
        R.string.style_strip,
        R.string.style_strip_removed,
        R.string.style_strip_stock,
        R.string.style_strip_edited,
        R.string.style_strip_back_to_stock,
        R.string.style_strip_gone,
        R.string.style_strip_restore_title,
        R.string.style_strip_restore_message,
    )

@Composable
private fun BarFileOption(
    runtime: Runtime,
    onEdit: (String) -> Unit,
    texts: BarTexts,
) {
    val spec = runtime.widgets.specs.firstOrNull { it.file.name == texts.file }
    val file = File(runtime.widgets.dir, texts.file)
    val stockFile = File(runtime.widgets.dir, texts.stockFile)
    val stock = remember(spec) { spec != null && runCatching { spec.file.readBytes().contentEquals(stockFile.readBytes()) }.getOrDefault(false) }
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf(false) }
    val actions = listOfNotNull(BarAction.Edit.takeIf { spec != null }, BarAction.Stock.takeIf { !stock })

    fun restore() {
        scope.launch(Dispatchers.IO) { runCatching { stockFile.copyTo(file, overwrite = true) } }
    }
    DropdownOption(
        stringResource(texts.label),
        value = {
            BasicText(
                stringResource(
                    when {
                        spec == null -> texts.removed
                        spec.program == null -> R.string.style_file_errors
                        stock -> texts.stock
                        else -> texts.edited
                    },
                ),
                style = Mono.copy(color = if (spec != null && spec.program == null) Palette.red else Palette.foreground),
            )
        },
    ) { close ->
        val labels = mapOf(BarAction.Edit to stringResource(R.string.home_edit), BarAction.Stock to stringResource(texts.backToStock))
        ChoicePopup(actions, null, BelowAnchorStart, onDismiss = close, onPick = { action ->
            when (action) {
                BarAction.Edit -> spec?.let { onEdit(it.file.absolutePath) }
                BarAction.Stock -> if (spec == null) restore() else restoring = true
            }
        }, label = { labels.getValue(it) })
    }
    OptionHint(if (spec == null) stringResource(texts.gone, file.name) else file.name)
    if (restoring) {
        ConfirmDialog(
            stringResource(texts.restoreTitle),
            stringResource(texts.restoreMessage),
            stringResource(R.string.style_replace),
            onDismiss = { restoring = false },
        ) {
            restoring = false
            restore()
        }
    }
}

private enum class BarAction {
    Edit,
    Stock,
}

@Composable
private fun ThemeSection(
    store: ThemeStore,
    onBrowse: () -> Unit,
    onInstall: () -> Unit,
    onRemove: (OmarchyTheme) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val current = store.current
    Heading(R.string.style_theme) {
        BracketAction(stringResource(R.string.style_browse), Palette.accent, onClick = onBrowse)
        BracketAction(stringResource(R.string.style_install), Palette.accent, onClick = onInstall)
    }
    InstallStatus(store)
    if (!store.complete) {
        DownloadPrompt(store.download, partial = store.themes.isNotEmpty()) { scope.launch { store.ensureRelease() } }
        Spacer(Modifier.height(8.dp))
    }
    if (store.themes.isNotEmpty()) {
        val start = store.themes.indexOfFirst { it.name == current?.name }.coerceAtLeast(0)
        LazyRow(
            Modifier.bleed(PanelPadding),
            state = rememberLazyListState(start),
            contentPadding = PaddingValues(horizontal = PanelPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(store.themes, key = { it.name }) { theme ->
                ThemeCard(theme, selected = theme.name == current?.name, Modifier.width(160.dp)) { scope.launch { store.apply(theme) } }
            }
        }
    }
    if (current?.own != null) {
        val source = remember(current) { ThemeDirs.sourceOf(current) }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                source?.label ?: stringResource(R.string.style_own_theme),
                Modifier.weight(1f),
                style = Mono.copy(color = Palette.muted),
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (source != null) BracketAction(stringResource(R.string.style_update), Palette.accent) { scope.launch { store.update(current) } }
            BracketAction(stringResource(R.string.style_remove), Palette.red) { onRemove(current) }
        }
    }
}

@Composable
private fun BackgroundSection(
    store: ThemeStore,
    wallpapers: dev.omalauncher.theme.WallpaperRotator,
    theme: OmarchyTheme,
    onWallpaper: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var removed by remember { mutableIntStateOf(0) }
    val backgrounds = remember(theme, store.background, removed) { theme.backgrounds() }
    var removing by remember { mutableStateOf<File?>(null) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { store.addBackground(uri) }
    }
    Heading(R.string.style_background)
    LazyRow(Modifier.bleed(PanelPadding), contentPadding = PaddingValues(horizontal = PanelPadding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(backgrounds, key = { it.path }) { file ->
            Thumbnail(
                file,
                selected = file == store.background,
                modifier = Modifier.width(120.dp).aspectRatio(16f / 10f),
                onClick = { scope.launch { store.setBackground(file) } },
                onLongClick = if (theme.isExtraBackground(file)) ({ removing = file }) else null,
            )
        }
        item(key = "add") {
            Box(
                Modifier
                    .width(120.dp)
                    .aspectRatio(16f / 10f)
                    .frame(2.dp, Palette.border, Palette.surface, radius = 12.dp)
                    .clickable { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                contentAlignment = Alignment.Center,
            ) {
                BasicText("[ ${stringResource(R.string.style_add_image)} ]", style = Mono.copy(color = Palette.accent))
            }
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !store.liveWallpaperActive) { runCatching { context.startActivity(store.liveWallpaperIntent()) } }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (store.liveWallpaperActive) {
            BasicText(
                stringResource(R.string.style_wallpaper_active),
                style = Mono.copy(color = Palette.green),
            )
        } else {
            BasicText("[ ${stringResource(R.string.style_wallpaper_use)} ]", style = Mono.copy(color = Palette.accent))
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onWallpaper)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(stringResource(R.string.wallpaper_auto_title), style = Mono)
            BasicText(
                wallpaperSummary(wallpapers.config),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (wallpapers.config.enabled && wallpapers.config.sources.isNotEmpty()) {
            BracketAction(
                label = stringResource(if (wallpapers.rotating) R.string.wallpaper_changing else R.string.wallpaper_next_short),
                color = if (wallpapers.rotating) Palette.muted else Palette.accent,
            ) { if (!wallpapers.rotating) scope.launch { wallpapers.rotateNow(manual = true) } }
        }
    }
    removing?.let { file ->
        ConfirmDialog(
            stringResource(R.string.style_remove_background_title),
            stringResource(R.string.style_remove_deleted),
            stringResource(R.string.style_remove),
            onDismiss = { removing = null },
        ) {
            removing = null
            scope.launch {
                store.removeBackground(file)
                removed++
            }
        }
    }
}

@Composable
private fun HomePreview(runtime: Runtime) {
    val columns = runtime.style.style[Style.COLUMNS]
    val apps = familiarApps(runtime, columns + 4)
    val mono = LauncherStyle.monochromeIcons
    val bare = LauncherStyle.bareAppIcons
    PreviewScreen {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            for (i in 0 until columns) {
                val app = apps.getOrNull(i)
                PreviewApp(app?.label ?: stringResource(R.string.style_preview_app), app?.icons(runtime)?.let { if (mono) it.second else it.first }, Modifier.weight(1f).aspectRatio(1f))
            }
        }
        if (LauncherStyle.recentApps) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .then(if (bare) Modifier else Modifier.tile())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (app in apps.drop(columns)) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        PreviewIcon(app.label, app.icons(runtime).let { if (mono) it.second else it.first }, 30.dp, strip = true)
                    }
                }
            }
        }
        if (LauncherStyle.promptBar) Box(Modifier.fillMaxWidth().height(32.dp).tile())
    }
}

@Composable
private fun PreviewApp(
    label: String,
    icon: ImageBitmap?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier.tileFrame(focused = false).padding(4.dp)) {
        val showLabel = showsLabel()
        val iconSize = tileIconSize(showLabel)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            PreviewIcon(label, icon, iconSize)
            if (showLabel) TileLabel(label)
        }
    }
}

@Composable
private fun PreviewIcon(
    label: String,
    icon: ImageBitmap?,
    size: Dp,
    strip: Boolean = false,
) {
    val mono = LauncherStyle.monochromeIcons
    when {
        LauncherStyle.bareAppIcons && (mono || icon == null) ->
            IconBadge(size) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(size * 0.75f), colorFilter = ColorFilter.tint(Palette.accent))
                } else {
                    BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Body))
                }
            }
        icon != null -> Image(icon, null, Modifier.size(size * if (mono && strip) 0.85f else 1f), colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null)
        else -> BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Large))
    }
}

@Composable
private fun WidgetPreview() {
    PreviewScreen {
        Box(Modifier.fillMaxWidth().height(40.dp).tile())
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            Box(Modifier.weight(1f).fillMaxHeight().tile())
            Box(Modifier.weight(1f).fillMaxHeight().tile(focused = true))
        }
    }
}

@Composable
private fun PreviewScreen(content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        OptionLabel(stringResource(R.string.style_preview))
        Column(
            Modifier
                .weight(1f)
                .clip(LauncherStyle.shape(12.dp))
                .background(Palette.surface)
                .padding(EdgeGap),
            verticalArrangement = Arrangement.spacedBy(HomeGap),
            content = content,
        )
    }
}

@Composable
private fun PreviewLabel() = BasicText(stringResource(R.string.style_preview), Modifier.padding(top = 12.dp, bottom = 4.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

@Composable
private fun Heading(
    @StringRes text: Int,
    actions: @Composable RowScope.() -> Unit = {},
) {
    ActionsRow(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), actions) {
        BasicText(stringResource(text), style = Mono.copy(color = Palette.accent), softWrap = false)
    }
}

@Composable
private fun IconPackOption(style: StyleStore) {
    val context = LocalContext.current
    val packs by produceState(emptyList<Pair<String, String>>()) { value = withContext(Dispatchers.IO) { IconPack.installed(context) } }
    val selected = style.style[Style.ICON_PACK]
    val none = stringResource(R.string.style_icon_pack_none)
    val names = packs.toMap()
    val options = listOf<String?>(null) + packs.map { it.first } + listOfNotNull(selected?.takeIf { it !in names })
    val label = { pkg: String? -> if (pkg == null) none else names[pkg] ?: pkg }
    DropdownOption(
        stringResource(R.string.style_icon_pack),
        value = { BasicText(label(selected), Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { close ->
        ChoicePopup(options, selected, BelowAnchorStart, onDismiss = close, onPick = { pkg -> style.update { it.with(Style.ICON_PACK, pkg) } }, label = label)
    }
}

@Composable
private fun FontOption(
    families: List<String>,
    selected: String,
    label: (String) -> String = { it },
    onSelect: (String) -> Unit,
) {
    DropdownOption(
        stringResource(R.string.style_font),
        value = { BasicText(label(selected), Modifier.weight(1f, fill = false), style = Mono.copy(color = Palette.foreground), maxLines = 1, overflow = TextOverflow.Ellipsis) },
    ) { close ->
        ChoicePopup(families, selected, BelowAnchorStart, onDismiss = close, onPick = onSelect, label = label)
    }
}

@Composable
private fun DropdownOption(
    label: String,
    value: @Composable RowScope.() -> Unit,
    popup: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        Box(Modifier.weight(1f, fill = false)) {
            Row(
                Modifier
                    .frame(1.dp, Palette.border, radius = 12.dp)
                    .clickable { open = !open }
                    .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                value()
                Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted, Modifier.padding(start = 6.dp))
            }
            if (open) popup { open = false }
        }
    }
}

private val LabelWidth = 104.dp

@Composable
private fun OptionLabel(
    text: String,
    modifier: Modifier = Modifier,
) = BasicText(text, modifier.width(LabelWidth).padding(end = 8.dp), style = Mono.copy(color = Palette.muted))

@Composable
private fun OptionHint(
    text: String,
    modifier: Modifier = Modifier,
) = BasicText(text, modifier.padding(start = LabelWidth), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

@Composable
private fun Stepper(
    @StringRes label: Int,
    style: StyleStore,
    vararg settings: Setting.Number,
) {
    val all = settings.toList()
    val setting = all.first()
    val value = style.style[setting]
    fun set(v: Double) = style.update { it.with(all) { s -> v.coerceIn(s.range) } }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(stringResource(label))
        val minus = remember { FocusRequester() }
        val plus = remember { FocusRequester() }
        LeftToRight {
            Row(Modifier.frame(1.dp, Palette.border, radius = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                val down = value > setting.range.start
                val up = value < setting.range.endInclusive
                BasicText(
                    "−",
                    Modifier
                        .focusRequester(minus)
                        .passesKeys(plus)
                        .clickable(enabled = down) { set(ceil(value - 1)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Mono.copy(color = if (down) Palette.foreground else Palette.muted),
                )
                BasicText(Toml.format(value) + " dp", Modifier.widthIn(min = 64.dp), style = Mono.copy(textAlign = TextAlign.Center), softWrap = false)
                BasicText(
                    "+",
                    Modifier
                        .focusRequester(plus)
                        .passesKeys(minus)
                        .clickable(enabled = up) { set(floor(value + 1)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    style = Mono.copy(color = if (up) Palette.foreground else Palette.muted),
                )
            }
        }
        if (all.any { style.style[it] != it.default }) {
            BracketAction(stringResource(R.string.style_reset), Palette.muted, Modifier.passesKeys(minus, plus)) { style.update { it.with(all) { s -> s.default } } }
        }
    }
    if (style.style.common(all) == null) OptionHint(stringResource(R.string.style_differ_step), Modifier.padding(bottom = 4.dp))
}

@Composable
private fun NumberSlider(
    @StringRes label: Int,
    style: StyleStore,
    setting: Setting.Number,
) {
    val value = style.style[setting]
    val range = setting.range
    fun set(
        x: Float,
        width: Int,
    ) {
        val f = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        val v = Math.round((range.start + f * (range.endInclusive - range.start)) * 100) / 100.0
        style.update { it.with(setting, v) }
    }
    val accent = Palette.accent
    val track = Palette.surface
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(stringResource(label))
        Spacer(
            Modifier
                .weight(1f)
                .height(40.dp)
                .keyStepped(vertical = false) { by, fine ->
                    val span = range.endInclusive - range.start
                    val v = Math.round((value + by * span / (if (fine) 100 else 20)).coerceIn(range.start, range.endInclusive) * 100) / 100.0
                    if (v == value) return@keyStepped false
                    style.update { it.with(setting, v) }
                    true
                }.pointerInput(setting) { detectTapGestures { set(it.x, size.width) } }
                .pointerInput(setting) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        set(change.position.x, size.width)
                    }
                }.drawBehind {
                    val f = ((value - range.start) / (range.endInclusive - range.start)).toFloat().coerceIn(0f, 1f)
                    val line = 4.dp.toPx()
                    val thumbW = 10.dp.toPx()
                    val thumbH = 20.dp.toPx()
                    val cy = size.height / 2
                    drawRect(track, Offset(0f, cy - line / 2), Size(size.width, line))
                    drawRect(accent, Offset(0f, cy - line / 2), Size(size.width * f, line))
                    drawRoundRect(accent, Offset((size.width - thumbW) * f, cy - thumbH / 2), Size(thumbW, thumbH), CornerRadius(3.dp.toPx() * LauncherStyle.cornerScale))
                },
        )
        BasicText(Toml.format(value), Modifier.widthIn(min = 56.dp).padding(start = 12.dp), style = Mono.copy(textAlign = TextAlignEnd), softWrap = false)
        BracketAction(stringResource(R.string.style_reset), Palette.muted) { style.update { it.with(setting, setting.default) } }
    }
}

@Composable
private fun Flag(
    @StringRes label: Int,
    @StringRes on: Int,
    @StringRes off: Int,
    style: StyleStore,
    vararg settings: Setting.Flag,
) {
    val all = settings.toList()
    val selected =
        when (style.style.common(all)) {
            true -> 0
            false -> 1
            null -> -1
        }
    StyleOption(label, listOf(stringResource(on), stringResource(off)), selected, stringResource(R.string.style_differ)) { i -> style.update { it.with(all) { i == 0 } } }
}

@Composable
private fun NumberOption(
    @StringRes label: Int,
    presets: List<Pair<Int, Double>>,
    setting: Setting.Number,
    style: StyleStore,
    unit: String = "",
) {
    val value = style.style[setting]
    StyleOption(label, presets.map { stringResource(it.first) }, presets.indexOfFirst { it.second == value }, Toml.format(value) + unit) { i ->
        style.update { it.with(setting, presets[i].second) }
    }
}

@Composable
private fun CountOption(
    @StringRes label: Int,
    setting: Setting.Count,
    style: StyleStore,
) {
    val counts = setting.range.toList()
    StyleOption(label, counts.map(Int::toString), counts.indexOf(style.style[setting])) { i -> style.update { it.with(setting, counts[i]) } }
}

@Composable
private fun StyleOption(
    @StringRes label: Int,
    options: List<String>,
    selected: Int,
    custom: String? = null,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(stringResource(label))
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Row(Modifier.frame(1.dp, Palette.border, radius = 12.dp)) {
                options.forEachIndexed { i, option ->
                    val active = i == selected
                    BasicText(
                        option,
                        Modifier
                            .background(if (active) Palette.accent else Color.Transparent)
                            .clickable { onSelect(i) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        style = Mono.copy(color = if (active) Palette.background else Palette.foreground),
                        softWrap = false,
                    )
                }
            }
        }
    }
    if (selected < 0 && custom != null) OptionHint(stringResource(R.string.style_custom, custom), Modifier.padding(bottom = 4.dp))
}

@Composable
private fun DownloadPrompt(
    state: ThemeDownload,
    partial: Boolean,
    onDownload: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(
            stringResource(if (partial) R.string.style_themes_downloading else R.string.style_themes_not_installed),
            style = Mono,
        )
        when (state) {
            is ThemeDownload.Running -> BasicText(stringResource(R.string.style_downloading, state.megabytes), style = Mono.copy(color = Palette.accent))
            is ThemeDownload.Failed -> {
                BasicText(stringResource(R.string.style_failed, state.message), style = Mono.copy(color = Palette.red))
                BracketAction(stringResource(R.string.style_retry), Palette.accent, onClick = onDownload)
            }
            ThemeDownload.Idle -> BracketAction(stringResource(R.string.style_download_themes), Palette.accent, onClick = onDownload)
        }
    }
}

@Composable
private fun ThemeCard(
    theme: OmarchyTheme,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val bg = theme.colors["background"].toColor()
    Column(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Palette.border, bg, radius = 12.dp)
            .clickable(onClick = onClick),
    ) {
        Thumbnail(theme.preview, selected = false, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f), onClick = null)
        Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(theme.title, Modifier.weight(1f), style = Mono.copy(color = theme.colors["foreground"].toColor(), fontSize = TextSize.Small), maxLines = 1)
            for (key in listOf("accent", "red", "green", "yellow")) {
                Box(Modifier.padding(start = 2.dp).size(8.dp).background(theme.colors[key].toColor()))
            }
        }
    }
}

@Composable
private fun Thumbnail(
    file: File,
    selected: Boolean,
    modifier: Modifier,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val image by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { decodeSampled(file, 480, 0)?.asImageBitmap() }
    }
    Box(
        modifier
            .frame(2.dp, if (selected) Palette.accent else Color.Transparent, Palette.surface, radius = 12.dp)
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.then(onLongClick?.let { Modifier.menuLongPresses(it) } ?: Modifier).combinedClickable(
                        onClick = onClick,
                        onLongClick =
                            onLongClick?.let {
                                {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    it()
                                }
                            },
                    )
                },
            ),
    ) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

private fun String?.toColor(): Color = hexColor(this) ?: Color.Gray
