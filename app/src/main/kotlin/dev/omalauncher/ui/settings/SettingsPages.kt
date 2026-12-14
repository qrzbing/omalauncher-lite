package dev.omalauncher.ui.settings

import androidx.compose.runtime.getValue
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.WidgetSpec
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LocalOverlayOverWallpaper
import dev.omalauncher.ui.LocalPanelBack
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.home.GesturesScreen
import dev.omalauncher.ui.home.PagesScreen
import dev.omalauncher.ui.home.WallpaperLayer
import dev.omalauncher.ui.placedWhile
import dev.omalauncher.ui.store.ShareWidgetScreen
import dev.omalauncher.ui.store.StoreScreen
import dev.omalauncher.widgets.render.Backdrop
import dev.omalauncher.widgets.render.LocalBackdrop

enum class SettingsPage {
    Settings,
    Style,
    Wallpaper,

    Pages,

    Themes,
    Store,

    FaceStore,

    AppStore,

    Licenses,
    Gestures,

    Permissions,
    Backup,
    HallOfFame,

    PanelStore,
}

fun SnapshotStateList<SettingsPage>.push(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at + 1, size) else add(page)
}

fun SnapshotStateList<SettingsPage>.pop(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at, size)
}

@Composable
fun SettingsPages(
    runtime: Runtime,
    stack: SnapshotStateList<SettingsPage>,
    homePage: Int,
    onClose: () -> Unit,
) {
    val close = { page: SettingsPage -> if (stack.indexOf(page) == 0) onClose() else stack.pop(page) }
    BackHandler(enabled = stack.isNotEmpty()) { close(stack.last()) }
    val showOwnBackground = !runtime.themes.liveWallpaperActive && runtime.themes.wallpaper == null
    val backdrop = remember(runtime) { Backdrop({ runtime.themes.background }, { 0.5f }) }
    Box(
        Modifier
            .fillMaxSize()
            .then(if (showOwnBackground) Modifier.background(Palette.background) else Modifier),
    ) {
        if (!runtime.themes.liveWallpaperActive) {
            WallpaperLayer(runtime.themes.wallpaper, offset = 0.5f)
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop, LocalOverlayOverWallpaper provides true) {
            val pages = stack.toList()
            val top = pages.lastIndex
            pages.forEachIndexed { i, page ->
                key(page) {
                    Box(Modifier.fillMaxSize().placedWhile { i == top }) {
                        CompositionLocalProvider(LocalPanelBack provides if (i == 0) null else ({ close(page) })) {
                            SettingsPage(runtime, page, stack, homePage, onDismiss = { close(page) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    runtime: Runtime,
    page: SettingsPage,
    stack: SnapshotStateList<SettingsPage>,
    homePage: Int,
    onDismiss: () -> Unit,
) {
    val close = onDismiss

    when (page) {
        SettingsPage.Settings ->
            SettingsScreen(
                runtime,
                onDismiss = close,
                onStyle = { stack.push(SettingsPage.Style) },
                onPages = { stack.push(SettingsPage.Pages) },
                onLicenses = { stack.push(SettingsPage.Licenses) },
                onGestures = { stack.push(SettingsPage.Gestures) },
                onPermissions = { stack.push(SettingsPage.Permissions) },
                onBackup = { stack.push(SettingsPage.Backup) },
                onHallOfFame = { stack.push(SettingsPage.HallOfFame) },
            )
        SettingsPage.Style ->
            StyleScreen(
                runtime,
                onDismiss = close,
                onBrowse = { stack.push(SettingsPage.Themes) },
                onWallpaper = { stack.push(SettingsPage.Wallpaper) },
                onEdit = runtime::edit,
            )
        SettingsPage.Wallpaper -> WallpaperScreen(runtime, onDismiss = close, onEdit = runtime::edit)
        SettingsPage.Pages -> {
            var sharing by remember { mutableStateOf<WidgetSpec?>(null) }
            Box(Modifier.fillMaxSize().placedWhile { sharing == null }) {
                PagesScreen(runtime, onDismiss = close, onEdit = runtime::edit, onShare = { sharing = it })
            }
            sharing?.let { spec ->
                ShareWidgetScreen(
                    spec,
                    publish = runtime.widgets.isOwnWidget(spec),
                    onDismiss = { sharing = null },
                )
            }
        }
        SettingsPage.Themes -> ThemeCatalogScreen(runtime.themes, onDismiss = close)
        SettingsPage.Store -> StoreScreen(runtime.widgets, homePage, runtime.themes.picked, onDismiss = close, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.FaceStore -> StoreScreen(runtime.widgets, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.Face, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.AppStore -> StoreScreen(runtime.widgets, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.App, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.PanelStore -> StoreScreen(runtime.widgets, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.Panel, onOpenApp = runtime::openOwlApp, gestures = runtime.gestures)
        SettingsPage.HallOfFame -> HallOfFameScreen(runtime.hallOfFame, onDismiss = close)
        SettingsPage.Licenses -> LicensesScreen(onDismiss = close)
        SettingsPage.Gestures -> {
            var sharing by remember { mutableStateOf<WidgetSpec?>(null) }
            Box(Modifier.fillMaxSize().placedWhile { sharing == null }) {
                GesturesScreen(runtime, onDismiss = close, onEdit = runtime::edit, onStore = { stack.push(SettingsPage.PanelStore) }, onShare = { sharing = it })
            }
            sharing?.let { spec ->
                ShareWidgetScreen(spec, publish = runtime.widgets.isOwnWidget(spec), onDismiss = { sharing = null })
            }
        }
        SettingsPage.Permissions -> PermissionsScreen(runtime, onDismiss = close)
        SettingsPage.Backup -> BackupScreen(runtime, onDismiss = close)
    }
}
