package dev.omalauncher.storage

import android.content.Context
import android.content.SharedPreferences
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Configuration, themes and state belonging to this Android application. */
object LauncherData {
    /** Downloaded themes and wallpapers. */
    fun omarchyDir(context: Context) = File(context.filesDir, "omarchy")

    /** The user's own themes. */
    fun userThemesDir(context: Context) = File(context.filesDir, "themes")

    /** The user's extra backgrounds, per theme. */
    fun userBackgroundsDir(context: Context) = File(context.filesDir, "backgrounds")

    /** Auto-wallpaper catalogs, cached images and state. */
    fun wallpaperDir(context: Context) = File(context.filesDir, "wallpaper")

    /** OWL widget files. */
    fun widgetsDir(context: Context) = File(context.filesDir, "widgets")

    /** style.toml and its defaults; see [dev.omalauncher.theme.StyleStore]. */
    fun styleDir(context: Context) = File(context.filesDir, "style")

    /** layout.toml, where home's tiles and pages are; see [dev.omalauncher.widgets.HomeStore]. */
    fun homeDir(context: Context) = File(context.filesDir, "home")

    /** User-imported custom app icons; referenced by `home/app-overrides.json`. */
    fun customIconsDir(context: Context) = File(context.filesDir, "icons")

    /** Settings that belong to no one store: setup, gestures and the home role. Keys carry their owner's prefix. */
    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** Manifest of the default configuration [dev.omalauncher.upgrade.Provisioner]. */
    const val LAUNCHER_MANIFEST = "launcher-managed.json"

    /** Deletes a directory without following symlinks; throws if anything is left. */
    fun deleteTree(dir: File) {
        val root = dir.toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(
                    d: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    runCatching { Os.chmod(d.toString(), Os.lstat(d.toString()).st_mode and 0x1ff or 0x1c0) }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                /** The walker lists a directory before [preVisitDirectory]: an unreadable one (mode 000) fails here first. */
                override fun visitFileFailed(
                    file: Path,
                    exc: IOException,
                ): FileVisitResult {
                    val path = file.toString()
                    val mode = runCatching { Os.lstat(path).st_mode }.getOrNull() ?: throw exc
                    if (!OsConstants.S_ISDIR(mode) || mode and 0x1c0 == 0x1c0) throw exc
                    Os.chmod(path, mode and 0x1ff or 0x1c0)
                    deleteTree(file.toFile())
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(
                    d: Path,
                    exc: IOException?,
                ): FileVisitResult {
                    Files.delete(d)
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }
}
