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
import dev.omalauncher.ui.LocalPanelBack
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.home.GesturesScreen
import dev.omalauncher.ui.home.PagesScreen
import dev.omalauncher.ui.store.ShareWidgetScreen
import dev.omalauncher.ui.store.StoreScreen

/** The screens of the settings activity; each can also be opened on its own, from home or a widget. */
enum class SettingsPage {
    Settings,
    Style,

    /** Home's pages, to arrange, edit and remove. */
    Pages,

    /** The community themes, over the style screen or from the home menu's theme strip. */
    Themes,
    Store,

    /** The store on its faces, from the empty page left of page 1. */
    FaceStore,

    /** The store on its apps alone, from the drawer's app store tile. */
    AppStore,

    Licenses,
    Gestures,

    /** Every permission, to turn on or off. */
    Permissions,

}

/** Opens [page] over the ones in [stack]; one that's already open comes back to the top, closing what's over it. */
fun SnapshotStateList<SettingsPage>.push(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at + 1, size) else add(page)
}

/** Closes [page] and whatever was opened over it. */
fun SnapshotStateList<SettingsPage>.pop(page: SettingsPage) {
    val at = indexOf(page)
    if (at >= 0) removeRange(at, size)
}

/**
 * The open settings screens, each drawn over the one that opened it, as they were
 * over home. [homePage] is the home page the store puts widgets on. Closing the
 * first one calls [onClose] instead, so it stays drawn until the window goes.
 */
@Composable
fun SettingsPages(
    runtime: Runtime,
    stack: SnapshotStateList<SettingsPage>,
    homePage: Int,
    onClose: () -> Unit,
) {
    val close = { page: SettingsPage -> if (stack.indexOf(page) == 0) onClose() else stack.pop(page) }
    // The screens' own back handlers (a store page, a license) come later, so they go first.
    BackHandler(enabled = stack.isNotEmpty()) { close(stack.last()) }
    Box(Modifier.fillMaxSize().background(Palette.background)) {
        stack.toList().forEachIndexed { i, page ->
            key(page) {
                // One opened from another has a chevron back to it instead of the ✕.
                CompositionLocalProvider(LocalPanelBack provides if (i == 0) null else ({ close(page) })) {
                    SettingsPage(runtime, page, stack, homePage, onDismiss = { close(page) })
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
            )
        SettingsPage.Style -> StyleScreen(runtime, onDismiss = close, onBrowse = { stack.push(SettingsPage.Themes) }, onEdit = runtime::edit)
        SettingsPage.Pages -> {
            var sharing by remember { mutableStateOf<WidgetSpec?>(null) }
            PagesScreen(runtime, onDismiss = close, onEdit = runtime::edit, onShare = { sharing = it })
            sharing?.let { spec ->
                ShareWidgetScreen(
                    spec,
                    publish = runtime.widgets.isOwnWidget(spec),
                    onDismiss = { sharing = null },
                )
            }
        }
        SettingsPage.Themes -> ThemeCatalogScreen(runtime.themes, onDismiss = close)
        SettingsPage.Store -> StoreScreen(runtime.widgets, homePage, runtime.themes.picked, onDismiss = close, onOpenApp = runtime::openOwlApp)
        SettingsPage.FaceStore -> StoreScreen(runtime.widgets, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.Face, onOpenApp = runtime::openOwlApp)
        SettingsPage.AppStore -> StoreScreen(runtime.widgets, homePage, runtime.themes.picked, onDismiss = close, initialKind = OwlKind.App, onOpenApp = runtime::openOwlApp)
        SettingsPage.Licenses -> LicensesScreen(onDismiss = close)
        SettingsPage.Gestures -> GesturesScreen(runtime, onDismiss = close, onEdit = runtime::edit)
        SettingsPage.Permissions -> PermissionsScreen(runtime, onDismiss = close)
    }
}
