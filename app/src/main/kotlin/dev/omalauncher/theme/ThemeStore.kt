package dev.omalauncher.theme

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.edit
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.R
import dev.omalauncher.system.assetText
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.decodeForScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CopyOnWriteArraySet

private const val TAG = "themes"

class BundledTheme(
    val name: String,
    val colors: Map<String, String>,
) {
    val title get() = titleOf(name)
}

sealed interface ThemeInstall {
    data object Idle : ThemeInstall

    data class Running(
        val name: String,
        val megabytes: Int,
    ) : ThemeInstall

    data class Failed(
        val error: ThemeError,
    ) : ThemeInstall
}

data class ThemeError(
    @StringRes val reason: Int?,
    val detail: String = "",
)

internal class ThemeFailure(
    @StringRes val reason: Int,
) : Exception()

sealed interface ThemeDownload {
    data object Idle : ThemeDownload

    data class Running(
        val megabytes: Int,
    ) : ThemeDownload

    data class Failed(
        val message: String,
    ) : ThemeDownload
}
class ThemeStore(
    private val context: Context,
    private val style: StyleStore,
) {
    private val release = OmarchyRelease(LauncherData.omarchyDir(context))
    private val dirs = themeDirs(context)

    var themes by mutableStateOf<List<OmarchyTheme>>(emptyList())
        private set
    var current by mutableStateOf<OmarchyTheme?>(null)
        private set
    var background by mutableStateOf<File?>(null)
        private set
    var wallpaper by mutableStateOf<ImageBitmap?>(null)
        private set
    var download by mutableStateOf<ThemeDownload>(ThemeDownload.Idle)
        private set
    var onManualBackground: () -> Unit = {}
    val bundled: List<BundledTheme> by lazy {
        context.assets.list("themes").orEmpty().sorted().map { file ->
            val text = context.assetText("themes/$file")
            BundledTheme(file.removeSuffix(".toml"), ThemeColors.resolve(ThemeColors.parse(text)))
        }
    }

    val choices: List<BundledTheme> by derivedStateOf {
        val own = themes.filter { it.own != null }.associateBy { it.name }
        bundled.map { b -> own[b.name]?.let { BundledTheme(it.name, it.colors) } ?: b } +
            own.values.filter { t -> bundled.none { it.name == t.name } }.map { BundledTheme(it.name, it.colors) }
    }
    val picked get() = style.style[Style.THEME] ?: DEFAULT_THEME

    fun pick(theme: BundledTheme) {
        onManualBackground()
        Palette.apply(theme.colors)
        style.update { it.with(Style.THEME, theme.name).with(Style.BACKGROUND, null) }
    }

    suspend fun applyPicked(): Boolean {
        val theme = themes.firstOrNull { it.name == picked } ?: return false
        val backgrounds = theme.backgrounds()
        val bgName = style.style[Style.BACKGROUND]
        val bg = bgName?.let(theme::backgroundNamed)
        if (bgName != null && bg == null) style.report("background: \"$bgName\" isn't one of ${theme.name}'s backgrounds; showing its first")
        val target = bg ?: backgrounds.firstOrNull()
        when {
            theme.name != current?.name || theme.colors != current?.colors -> show(theme, target)
            target != background -> showBackground(target)
        }
        return true
    }

    fun loadPalette() {
        runCatching { ThemeColors.resolve(ThemeColors.parse(context.assetText("themes/$picked.toml"))) }
            .recoverCatching { checkNotNull(dirs.load(picked)).colors }
            .onSuccess { Palette.apply(it) }
    }

    var liveWallpaperActive by mutableStateOf(false)
        private set

    suspend fun refreshLiveWallpaper() {
        val live = withContext(Dispatchers.IO) {
            WallpaperManager.getInstance(context).wallpaperInfo?.packageName == context.packageName
        }
        liveWallpaperActive = live
        if (!live && wallpaper == null) wallpaper = decodeWallpaper(background)
    }

    private suspend fun decodeWallpaper(file: File?) = file?.let { withContext(Dispatchers.IO) { decodeForScreen(it, context)?.asImageBitmap() } }
    fun liveWallpaperIntent(): Intent =
        Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(context, OmarchyWallpaperService::class.java))

    fun hasCurrentRelease() = release.isCurrent()

    var loaded by mutableStateOf(false)
        private set

    suspend fun load() {
        try {
            restoreSaved()
        } finally {
            loaded = true
        }
    }

    private suspend fun restoreSaved() {
        themes = withContext(Dispatchers.IO) { scan() }
        val theme = themes.firstOrNull { it.name == picked } ?: return
        current = theme
        Palette.apply(theme.colors)
        val bg =
            WallpaperRotator.activeFile(context)
                ?: style.style[Style.BACKGROUND]?.let(theme::backgroundNamed)
                ?: theme.backgrounds().firstOrNull()
        val stale = wallpaper != null && bg != background
        background = bg
        refreshLiveWallpaper()
        if (stale && !liveWallpaperActive) wallpaper = decodeWallpaper(bg)
    }

    suspend fun reload() {
        load()
    }

    suspend fun rescan() {
        themes = withContext(Dispatchers.IO) { scan() }
    }

    private fun scan(): List<OmarchyTheme> = dirs.scan { name, e -> Log.w(TAG, "bad theme $name", e) }

    private val downloading = Mutex()

    var complete by mutableStateOf(release.isCurrent())
        private set
    private val firstBackgrounds: Map<String, String> by lazy {
        runCatching { context.assetText("theme-backgrounds.txt").lines() }
            .getOrDefault(emptyList())
            .mapNotNull { line -> line.split(' ', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
            .toMap()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val prefetches = HashMap<String, Deferred<String?>>()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun prefetch(name: String): Deferred<String?> {
        prefetches[name]?.let { if (!it.isCompleted || it.getCompleted() == null) return it }
        return scope.async(Dispatchers.IO) {
            if (complete || dirs.hasColors(name)) return@async null
            try {
                release.downloadTheme(name, firstBackgrounds[name])
                null
            } catch (e: Exception) {
                Log.e(TAG, "theme $name failed", e)
                e.message ?: e.toString()
            }
        }.also { prefetches[name] = it }
    }

    suspend fun fetchPicked(): String? {
        prefetch(picked).await()?.let { return it }
        downloading.withLock {
            themes = withContext(Dispatchers.IO) { scan() }
            applyPicked()
        }
        return null
    }

    suspend fun ensureRelease(): Boolean =
        downloading.withLock {
            if (hasCurrentRelease()) return@withLock true
            prefetches.values.toList().forEach { it.join() }
            if (!downloadThemes()) return@withLock false
            if (current == null) applyPicked() else reload()
            true
        }

    private suspend fun downloadThemes(): Boolean =
        withContext(Dispatchers.IO) {
            download = ThemeDownload.Running(0)
            try {
                val files = ReleaseFiles.parse(context.assetText(RELEASE_FILES))
                check(files.ref == RELEASE) { "$RELEASE_FILES is for ${files.ref}, rerun scripts/fetch-theme-colors.sh" }
                release.download(files, picked, dirs.user) { download = ThemeDownload.Running(it) }
                themes = scan()
                complete = true
                download = ThemeDownload.Idle
                true
            } catch (e: Exception) {
                Log.e(TAG, "download failed", e)
                download = ThemeDownload.Failed(e.message ?: e.toString())
                false
            }
        }

    val catalog = ThemeCatalog(context.cacheDir)

    var installing by mutableStateOf<ThemeInstall>(ThemeInstall.Idle)
        private set
    suspend fun install(url: String) {
        if (installing is ThemeInstall.Running) return
        val repo = ThemeRepo.parse(url)
        if (repo == null) {
            installing = ThemeInstall.Failed(ThemeError(R.string.store_theme_not_github, url.trim()))
            return
        }
        val name = repo.themeName
        installing = ThemeInstall.Running(name, 0)
        val staging = File(dirs.user.parentFile, ".theme-install")
        val done =
            withContext(Dispatchers.IO) {
                runCatching {
                    LauncherData.deleteTree(staging)
                    unpackTarball(repo.tarball, staging, { installing = ThemeInstall.Running(name, it) }, maxMegabytes = 200) { path ->
                        val depth = path.count { it == '/' }
                        val image = path.substringAfterLast('.').lowercase() in IMAGE_EXTENSIONS
                        (depth == 0 && (path in setOf("colors.toml", "alacritty.toml") || image) ||
                            depth == 1 && path.startsWith("backgrounds/") && image) && path != "unlock.png"
                    }
                    ThemeDirs.colorsOf(staging) ?: throw ThemeFailure(R.string.store_theme_no_colors)
                    File(staging, ThemeDirs.SOURCE_MARKER).writeText(repo.url + "\n")
                    val target = File(dirs.user, name)
                    val screenshot =
                        catalog.entryFor(repo)?.let { catalog.image(it) }
                            ?: File(target, ThemeDirs.CATALOG_PREVIEW).takeIf { it.isFile }
                    runCatching { screenshot?.copyTo(File(staging, ThemeDirs.CATALOG_PREVIEW), overwrite = true) }
                        .onFailure { Log.w(TAG, "no catalog preview for $name", it) }
                    dirs.user.mkdirs()
                    LauncherData.deleteTree(target)
                    if (!staging.renameTo(target)) throw ThemeFailure(R.string.store_theme_cant_move)
                }.onFailure { runCatching { LauncherData.deleteTree(staging) } }
            }
        done.exceptionOrNull()?.let { e ->
            Log.e(TAG, "installing $url failed", e)
            installing =
                ThemeInstall.Failed(
                    when (e) {
                        is FileNotFoundException -> ThemeError(R.string.store_theme_not_on_github, repo.label)
                        is ThemeFailure -> ThemeError(e.reason)
                        else -> ThemeError(null, e.message ?: e.toString())
                    },
                )
            return
        }
        rescan()
        themes.firstOrNull { it.name == name }?.let { apply(it) }
        installing = ThemeInstall.Idle
    }

    suspend fun update(theme: OmarchyTheme) {
        ThemeDirs.sourceOf(theme)?.let { install(it.url) }
    }

    fun clearInstallError() {
        if (installing is ThemeInstall.Failed) installing = ThemeInstall.Idle
    }
    suspend fun remove(theme: OmarchyTheme) {
        val own = theme.own ?: return
        withContext(Dispatchers.IO) { LauncherData.deleteTree(own) }
        rescan()
        if (current?.name != theme.name) return
        val next = themes.firstOrNull { it.name == theme.name } ?: themes.firstOrNull { it.name == DEFAULT_THEME } ?: themes.firstOrNull()
        if (next != null) {
            apply(next)
        } else {
            current = null
            bundled.firstOrNull { it.name == DEFAULT_THEME }?.let(::pick)
        }
    }

    suspend fun apply(theme: OmarchyTheme) {
        onManualBackground()
        style.update { it.with(Style.THEME, theme.name).with(Style.BACKGROUND, null) }
        show(theme, theme.backgrounds().firstOrNull())
    }

    private suspend fun show(
        theme: OmarchyTheme,
        bg: File?,
    ) {
        current = theme
        Palette.apply(theme.colors)
        showBackground(bg)
    }

    suspend fun setBackground(file: File?) {
        onManualBackground()
        style.update { it.with(Style.BACKGROUND, file?.name) }
        showBackground(file)
    }

    suspend fun applyRotatedBackground(file: File) {
        if (!file.isFile) return
        showBackground(file)
    }

    private suspend fun showBackground(file: File?) {
        background = file
        wallpaper = if (liveWallpaperActive) null else decodeWallpaper(file)
        changeListeners.forEach { it() }
    }

    suspend fun followStyle() {
        rescan()
        if (applyPicked()) return
        val name = picked
        val bundledTheme = bundled.firstOrNull { it.name == name }
        if (bundledTheme == null || complete) {
            style.report("theme: no theme named \"$name\" in the launcher themes directories")
            return
        }
        Palette.apply(bundledTheme.colors)
        fetchPicked()?.let { style.report("theme: \"$name\" couldn't be downloaded: $it") }
    }
    suspend fun addBackground(uri: Uri) {
        val theme = current ?: return
        val file = withContext(Dispatchers.IO) {
            val dir = File(dirs.backgrounds, theme.name)
            val type = context.contentResolver.getType(uri)
            val ext = when (type) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                else -> "jpg"
            }
            val out = File(dir, "image-${System.currentTimeMillis()}.$ext")
            runCatching {
                dir.mkdirs()
                val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
                if (type in listOf("image/png", "image/webp", "image/jpeg")) {
                    input.use { i -> out.outputStream().use { i.copyTo(it) } }
                } else {
                    val bmp = input.use(BitmapFactory::decodeStream) ?: error("can't decode $type")
                    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                }
                out
            }.onFailure {
                out.delete()
                Log.e(TAG, "background not added", it)
            }.getOrNull()
        } ?: return
        setBackground(file)
    }
    suspend fun removeBackground(file: File) {
        val theme = current ?: return
        if (!theme.isExtraBackground(file)) return
        withContext(Dispatchers.IO) { file.delete() }
        if (file != background) return
        style.update { it.with(Style.BACKGROUND, null) }
        showBackground(theme.backgrounds().firstOrNull())
    }

    companion object {
        const val RELEASE_FILES = "omarchy-files.txt"
        const val OMARCHY_REF = "1b37ae97a9c2f52ed8ad156182f6b6505175d10e"
        const val BACKGROUNDS_REF = "9296ce85bd77913e15ec20176d72e6d57d698295"
        const val RELEASE = "$OMARCHY_REF $BACKGROUNDS_REF"
        private const val DEFAULT_THEME = "tokyo-night"

        val changeListeners = CopyOnWriteArraySet<() -> Unit>()

        fun prefs(context: Context) = context.getSharedPreferences("themes", Context.MODE_PRIVATE)

        private fun themeDirs(context: Context) =
            ThemeDirs(
                File(LauncherData.omarchyDir(context), "themes"),
                LauncherData.userThemesDir(context),
                LauncherData.userBackgroundsDir(context),
            )
        fun savedSelection(context: Context): Pair<Map<String, String>, File?>? {
            val saved = StyleStore.read(context)
            val name = saved[Style.THEME] ?: DEFAULT_THEME
            val theme = runCatching { themeDirs(context).load(name) }.getOrNull() ?: return null
            val bg =
                WallpaperRotator.activeFile(context)
                    ?: saved[Style.BACKGROUND]?.let(theme::backgroundNamed)
                    ?: theme.backgrounds().firstOrNull()
            return theme.colors to bg
        }
    }
}
