package dev.omalauncher

import android.content.Context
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
import dev.omalauncher.apps.AppUsage
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.apps.androidShortcutKey
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.theme.LauncherFont
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.bitmapMask
import dev.omalauncher.ui.decodeImageIcon
import dev.omalauncher.ui.decodeSvgIcon
import dev.omalauncher.ui.home.Gestures
import dev.omalauncher.ui.home.HomeInput
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.upgrade.Provisioner
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.runtime.Dictation
import dev.omalauncher.widgets.runtime.NotificationDots
import dev.omalauncher.widgets.runtime.PhoneCalendar
import dev.omalauncher.widgets.runtime.PhoneLocation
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

/** Process-wide Android launcher services and private configuration. */
class Runtime(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e(TAG, "background job failed", e) })
    val input = HomeInput()
    val style = StyleStore(context)
    val launcherFont = LauncherFont(style, context.resources).also { it.restore() }
    val gestures = Gestures(context, style)
    val androidApps = AndroidAppCatalog(context)
    val usage = AppUsage(context)
    val themes = ThemeStore(context, style)
    val widgets = WidgetEngine(context, this)
    val dictation = Dictation(context)
    val location = PhoneLocation(context)
    val calendar = PhoneCalendar(context)
    private val launcherFiles = Provisioner(context.filesDir, LauncherData.LAUNCHER_MANIFEST, listOf(widgets::managed, style::managed))
    private val prefs = LauncherData.prefs(context)
    private var started = false

    var launcherReady by mutableStateOf(prefs.getBoolean(SETUP_DONE, false))
        private set

    init {
        themes.loadPalette()
        style.onExternalChange = { old, new ->
            val changed = new.changed(old)
            if (Style.THEME.key in changed || Style.BACKGROUND.key in changed) scope.launch { themes.followStyle() }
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
            if (launcherReady) scope.launch { themes.ensureRelease() }
        }
    }

    fun finishWelcome() {
        prefs.edit().putBoolean(SETUP_DONE, true).apply()
        launcherReady = true
        scope.launch { themes.ensureRelease() }
    }

    val appsListed get() = androidApps.listed && widgets.loaded

    fun shortcutIcon(shortcut: Shortcut, mono: Boolean): ImageBitmap? {
        androidKeyOf(shortcut)?.let { return if (mono) androidApps.masks[it] else androidApps.icons[it] }
        return shortcut.owl?.let { file -> widgets.specs.app(file)?.let { owlIcon(it, mono) } }
    }

    /**
     * Owl apps' icons and silhouettes, by their SVG (or image) and the accent they were drawn in: a theme change draws
     * them anew, and drops the ones in the accent before once it has.
     */
    private val owlIcons = mutableStateMapOf<Pair<String, Int>, Pair<ImageBitmap, ImageBitmap>>()

    /** Icons drawn, or being drawn, into [owlIcons]; those with nothing to draw stay here and out of it. */
    private val owlIconsAsked = ConcurrentHashMap.newKeySet<Pair<String, Int>>()

    /**
     * An owl app's icon, or its silhouette; null if it has none. An SVG is drawn with `currentColor` in the theme's
     * accent, an asset's image (a PNG) as it is.
     */
    fun owlIcon(
        spec: WidgetSpec,
        mono: Boolean,
    ): ImageBitmap? {
        val program = spec.program ?: return null
        val key = program.iconKey ?: return null
        val accent = Palette.accent.toArgb()
        val drawn =
            owlIcons[key to accent] ?: run {
                // Drawn off the main thread, as Android's icons are: an SVG is slow to draw, and a theme change drew all of them in one frame.
                if (owlIconsAsked.add(key to accent)) {
                    scope.launch {
                        val icon = withContext(Dispatchers.Default) { drawOwlIcon(program, accent) } ?: return@launch
                        owlIcons[key to accent] = icon
                        owlIcons.keys.removeAll { it.first == key && it.second != accent }
                        owlIconsAsked.removeAll { it.first == key && it.second != accent }
                    }
                }
                // Until then, the one drawn in the accent before.
                owlIcons.entries.firstOrNull { it.key.first == key }?.value
            }
        return if (mono) drawn?.second else drawn?.first
    }

    /** Draws [specs]' icons in the accent now, all at once off the main thread: at start, so home and the recent apps have them from the first frame. */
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
        val size = (52 * context.resources.displayMetrics.density).toInt()
        val image = program.iconImage
        val bmp = if (image != null) decodeImageIcon(image, size) else decodeSvgIcon(program.icon!!, size, accent)
        return bmp?.let { it.asImageBitmap() to bitmapMask(it).asImageBitmap() }
    }

    /**
     * A pinned app's name as the drawer shows it, so it follows the phone's language and the app's updates; the name
     * it was pinned with while its app is gone or not listed yet. An owl app's follows its file's name.
     */
    fun shortcutLabel(shortcut: Shortcut) =
        androidKeyOf(shortcut)?.let { androidApps.labels[it] }
            ?: shortcut.owl?.let { widgets.specs.app(it)?.name }
            ?: shortcut.label

    /** Whether a pinned Android app or shortcut has a notification dot. */
    fun hasDot(shortcut: Shortcut) =
        shortcut.component?.let { NotificationDots.has(it.packageName, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { NotificationDots.has(it.packageName, shortcut.profile, it.id) }
            ?: false

    /** A pinned Android app's or shortcut's key in [androidApps]; null for an OWL app. */
    private fun androidKeyOf(shortcut: Shortcut) =
        shortcut.component?.let { androidApps.pinned(it, shortcut.profile)?.key ?: androidAppKey(it, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { androidShortcutKey(it, shortcut.profile) }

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

    /** Opens one of this launcher's configuration files in the native editor. */
    fun edit(path: String? = null) {
        InstantActivity.startInstantly(context, EditorActivity.intent(context, path))
    }

    companion object {
        private const val TAG = "runtime"
        private const val SETUP_DONE = "setup_done"
    }
}
