package dev.omalauncher

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.apps.AppOverrides
import dev.omalauncher.apps.AppUsage
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.apps.androidShortcutKey
import dev.omalauncher.storage.BackupSummary
import dev.omalauncher.storage.ConfigBackup
import dev.omalauncher.storage.ExportResult
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.storage.RestoreResult
import dev.omalauncher.theme.LauncherFont
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.theme.WallpaperRotator
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.bitmapMask
import dev.omalauncher.ui.decodeImageIcon
import dev.omalauncher.ui.decodeSvgIcon
import dev.omalauncher.ui.home.Gestures
import dev.omalauncher.ui.home.HomeInput
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.upgrade.Provisioner
import dev.omalauncher.widgets.LiveTileSettings
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.runtime.Dictation
import dev.omalauncher.widgets.runtime.LiveTileFeed
import dev.omalauncher.widgets.runtime.LiveTileNotifications
import dev.omalauncher.widgets.runtime.NotificationDots
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.PhoneLocation
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
class Runtime(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e(TAG, "background job failed", e) })
    val input = HomeInput()
    val style = StyleStore(context)
    val launcherFont = LauncherFont(style, context.resources).also { it.restore() }
    val gestures = Gestures(context, style)
    val appOverrides = AppOverrides(File(LauncherData.homeDir(context), "app-overrides.json"), LauncherData.customIconsDir(context))
    val androidApps = AndroidAppCatalog(context, appOverrides)
    val usage = AppUsage(context)
    val themes = ThemeStore(context, style)
    val wallpapers = WallpaperRotator(context, themes)
    val widgets = WidgetEngine(context, this)
    val liveTiles = LiveTileSettings(File(LauncherData.homeDir(context), "live-tiles.json"))
    val dictation = Dictation(context)

    val location = PhoneLocation(context)

    val calendar = PhoneCalendar(context)
    private val launcherFiles = Provisioner(context.filesDir, LauncherData.LAUNCHER_MANIFEST, listOf(widgets::managed, style::managed))
    val gitHubStars = dev.omalauncher.net.GitHubStars(context)
    val hallOfFame = dev.omalauncher.ui.settings.HallOfFamePosts(context)
    private val prefs = LauncherData.prefs(context)
    private var started = false

    var launcherReady by mutableStateOf(prefs.getBoolean(SETUP_DONE, false))
        private set

    init {
        themes.loadPalette()
        themes.onManualBackground = { wallpapers.clearActiveOverride() }
        style.onExternalChange = { old, new ->
            val changed = new.changed(old)
            if (Style.THEME.key in changed || Style.BACKGROUND.key in changed) {
                wallpapers.clearActiveOverride()
                scope.launch { themes.followStyle() }
            }
        }
        scope.launch {
            snapshotFlow { style.style[Style.FONT] }.drop(1).collect { launcherFont.apply() }
        }
        androidApps.iconsFirst = {
            usage.recent.take(20).filter { it.startsWith("a:") }.mapTo(HashSet()) { it.substringAfter(':') } + widgets.shortcuts.items.mapNotNull(::androidKeyOf)
        }
        androidApps.iconPack = style.style[Style.ICON_PACK]
        scope.launch {
            snapshotFlow { style.style[Style.ICON_PACK] }.drop(1).collect { androidApps.iconPack = it }
        }
        androidApps.start()
    }

    fun start() {
        if (started) return
        started = true
        scope.launch {
            withContext(Dispatchers.IO) { launcherFiles.sync() }
            widgets.start()
            themes.load()
            style.start()
            wallpapers.start()
            if (launcherReady) scope.launch { themes.ensureRelease() }
        }
    }

    fun finishWelcome() {
        prefs.edit { putBoolean(SETUP_DONE, true) }
        launcherReady = true
        scope.launch { themes.ensureRelease() }
    }
    val appsListed get() = androidApps.listed && widgets.allLoaded
    fun shortcutIcon(shortcut: Shortcut, mono: Boolean): ImageBitmap? {
        androidKeyOf(shortcut)?.let { return if (mono) androidApps.masks[it] else androidApps.icons[it] }
        return shortcut.owl?.let { file -> widgets.specs.app(file)?.let { owlIcon(it, mono) } }
    }

    fun enlargeShortcutIcon(shortcut: Shortcut) {
        androidKeyOf(shortcut)?.let(androidApps::enlargeIcon)
    }

    private val owlIcons = mutableStateMapOf<Pair<String, Int>, Pair<ImageBitmap, ImageBitmap>>()

    private val owlIconsAsked = ConcurrentHashMap.newKeySet<Pair<String, Int>>()

    fun owlIcon(
        spec: WidgetSpec,
        mono: Boolean,
    ): ImageBitmap? {
        val program = spec.program ?: return null
        val key = program.iconKey ?: return null
        val accent = Palette.accent.toArgb()
        val drawn =
            owlIcons[key to accent] ?: run {
                if (owlIconsAsked.add(key to accent)) {
                    scope.launch {
                        val icon = withContext(Dispatchers.Default) { drawOwlIcon(program, accent) } ?: return@launch
                        owlIcons[key to accent] = icon
                        owlIcons.keys.removeAll { it.first == key && it.second != accent }
                        owlIconsAsked.removeAll { it.first == key && it.second != accent }
                    }
                }
                owlIcons.entries.firstOrNull { it.key.first == key }?.value
            }
        return if (mono) drawn?.second else drawn?.first
    }

    suspend fun drawOwlIcons(specs: List<WidgetSpec>) {
        val accent = Palette.accent.toArgb()
        val programs = specs.mapNotNull { it.program }.filter { p -> p.iconKey.let { it != null && owlIconsAsked.add(it to accent) } }
        val drawn = withContext(Dispatchers.Default) { programs.map { p -> async { p.iconKey!! to drawOwlIcon(p, accent) } }.awaitAll() }
        for ((key, icon) in drawn) if (icon != null) owlIcons[key to accent] = icon
    }

    private fun drawOwlIcon(
        program: Program,
        accent: Int,
    ): Pair<ImageBitmap, ImageBitmap>? {
        val size = (156 * context.resources.displayMetrics.density).toInt()
        val image = program.iconImage
        val bmp = if (image != null) decodeImageIcon(image, size) else decodeSvgIcon(program.icon!!, size, accent)
        return bmp?.let { it.asImageBitmap() to bitmapMask(it).asImageBitmap() }
    }

    fun shortcutLabel(shortcut: Shortcut) =
        androidKeyOf(shortcut)?.let { appOverrides.labelOf(it) ?: androidApps.labels[it] }
            ?: shortcut.owl?.let { widgets.specs.app(it)?.name }
            ?: shortcut.label

    fun hasDot(shortcut: Shortcut) =
        shortcut.component?.let { NotificationDots.has(it.packageName, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { NotificationDots.has(it.packageName, shortcut.profile, it.id) }
            ?: false

    fun liveTileFeed(shortcut: Shortcut): LiveTileFeed? {
        val pkg = shortcut.component?.packageName ?: shortcut.androidShortcut?.packageName ?: return null
        return LiveTileNotifications.feed(pkg, shortcut.profile)
    }

    fun clearLiveTileRecent(shortcut: Shortcut) {
        val pkg = shortcut.component?.packageName ?: shortcut.androidShortcut?.packageName ?: return
        LiveTileNotifications.clearRecent(pkg, shortcut.profile)
    }

    fun openLiveNotification(
        shortcut: Shortcut,
        key: String,
    ) {
        if (!LiveTileNotifications.open(context, key)) open(shortcut)
    }

    val notificationAccessGranted: Boolean get() = widgets.media.granted

    fun openNotificationAccessSettings() = widgets.media.openAccessSettings()

    internal fun androidKeyOf(shortcut: Shortcut) =
        shortcut.component?.let { androidApps.pinned(it, shortcut.profile)?.key ?: androidAppKey(it, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { androidShortcutKey(it, shortcut.profile) }

    internal fun originalLabelOf(key: String): String? =
        androidApps.byKey[key]?.originalLabel
            ?: androidApps.shortcuts.firstOrNull { it.key == key }?.originalLabel

    fun open(shortcut: Shortcut) {
        shortcut.component?.let { c -> androidApps.pinned(c, shortcut.profile)?.let(androidApps::open) ?: androidApps.open(c, shortcut.profile) }
        shortcut.androidShortcut?.let { androidApps.open(it, shortcut.profile) }
        shortcut.owl?.let(::openOwlApp)
    }

    fun openSettings(page: SettingsPage = SettingsPage.Settings, homePage: Int? = null) {
        InstantActivity.startInstantly(context, SettingsActivity.intent(context, page, homePage))
    }

    fun openOwlApp(name: String) {
        if (widgets.isApp(name)) InstantActivity.startInstantly(context, OwlAppActivity.intent(context, name))
    }
    fun edit(path: String? = null) {
        InstantActivity.startInstantly(context, EditorActivity.intent(context, path))
    }

    suspend fun exportBackup(uri: Uri): ExportResult =
        withContext(Dispatchers.IO) {
            val out = context.contentResolver.openOutputStream(uri) ?: error("Couldn't open destination file")
            out.use {
                ConfigBackup.export(
                    filesDir = context.filesDir,
                    prefsProvider = { name -> context.getSharedPreferences(name, Context.MODE_PRIVATE) },
                    output = it,
                    versionName = BuildConfig.VERSION_NAME,
                    packageName = context.packageName,
                )
            }
        }

    suspend fun inspectBackup(uri: Uri): BackupSummary =
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: error("Couldn't open backup file")
            input.use { ConfigBackup.inspect(it) }
        }

    suspend fun restoreBackup(uri: Uri): RestoreResult =
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: error("Couldn't open backup file")
            val seededKeys =
                widgets.managed()
                    .filter { it.policy == Policy.Seeded }
                    .mapTo(HashSet()) { it.file.relativeTo(context.filesDir).path }
            input.use {
                ConfigBackup.restore(
                    filesDir = context.filesDir,
                    prefsProvider = { name -> context.getSharedPreferences(name, Context.MODE_PRIVATE) },
                    input = it,
                    seededKeys = seededKeys,
                    beforeApply = { withContext(Dispatchers.Main) { stopForRestore() } },
                )
            }
        }

    private fun stopForRestore() {
        style.stopForRestore()
        wallpapers.stopForRestore()
        widgets.stopForRestore()
    }

    companion object {
        private const val TAG = "runtime"
        private const val SETUP_DONE = "setup_done"
    }
}
