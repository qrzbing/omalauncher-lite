package dev.omalauncher.storage

import android.content.SharedPreferences
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.writeAtomically
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupSummary(
    val version: Int,
    val app: String,
    val packageName: String,
    val versionName: String,
    val createdAt: Long,
    val fileCount: Int,
    val prefStores: List<String>,
    val hasLocalWallpaperFolders: Boolean,
)

data class ExportResult(
    val fileCount: Int,
    val prefCount: Int,
    val bytesWritten: Long,
)

data class RestoreResult(
    val summary: BackupSummary,
    val filesRestored: Int,
    val prefsRestored: Int,
)

/**
 * Exports and restores Omalauncher Lite configuration as a self-contained ZIP archive.
 *
 * Included under `files/`: `launcher-managed.json`, `style/` (excluding generated defaults/errors),
 * `home/` (excluding errors), `icons/`, user/store `widgets/` (`.owl` and `.market*.json`),
 * `widget-state/` JSON files (excluding Keystore-bound `.secret` files), `themes/`, and `backgrounds/`.
 *
 * Excluded: downloadable caches (`omarchy/`, `wallpaper/`), Keystore secrets (`.secret`),
 * call history (`voip-calls.json`, `calls.xml`), and transient preview/error directories.
 */
object ConfigBackup {
    const val FORMAT_VERSION = 1
    const val MIME_TYPE = "application/zip"
    private const val APP_ID = "omalauncher-lite"
    private const val MANIFEST_ENTRY = "manifest.json"
    private const val PREFS_ENTRY = "prefs.json"
    private const val FILES_PREFIX = "files/"
    private const val MANAGED_VERSION = 1
    internal const val MAX_ENTRIES = 2_000
    internal const val MAX_TOTAL_BYTES = 128L * 1024 * 1024

    private val PREF_STORES = listOf("launcher", "shortcuts", "widget_grid", "themes", "app_usage", "editor")

    private val LAUNCHER_PREF_KEYS =
        setOf(
            "setup_done",
            "home_role_asked",
            "home_layout_written",
            "gestures_in_style",
            "strip_height_px",
            "strip_width_px",
        )

    private val EXCLUDED_STOCK_WIDGETS = setOf(".stock-drawer.owl", ".stock-strip.owl")

    fun suggestedFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(nowMillis))
        return "omalauncher-lite-backup-$stamp.zip"
    }

    fun export(
        filesDir: File,
        prefsProvider: (String) -> SharedPreferences,
        output: OutputStream,
        versionName: String,
        packageName: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): ExportResult {
        val files = collectBackupFiles(filesDir)
        val (prefsJson, prefStores, prefCount) = encodePrefs(prefsProvider)
        val manifest =
            JSONObject()
                .put("version", FORMAT_VERSION)
                .put("app", APP_ID)
                .put("packageName", packageName)
                .put("versionName", versionName)
                .put("createdAt", nowMillis)
                .put("files", files.size)
                .put("prefs", JSONArray(prefStores))

        val counter = CountingOutputStream(output)
        ZipOutputStream(counter).use { zip ->
            writeZipBytes(zip, MANIFEST_ENTRY, (manifest.toString(2) + "\n").toByteArray(Charsets.UTF_8))
            writeZipBytes(zip, PREFS_ENTRY, (prefsJson.toString(2) + "\n").toByteArray(Charsets.UTF_8))
            for ((relPath, file) in files) {
                writeZipFile(zip, FILES_PREFIX + relPath, file)
            }
        }
        return ExportResult(fileCount = files.size, prefCount = prefCount, bytesWritten = counter.count)
    }

    fun inspect(
        input: InputStream,
        maxEntries: Int = MAX_ENTRIES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
    ): BackupSummary {
        var manifestText: String? = null
        var wallpaperToml: String? = null
        var fileCount = 0
        var entries = 0
        var totalBytes = 0L

        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= maxEntries) { "Backup archive has too many entries" }
                val name = entry.name
                if (entry.isDirectory) continue
                when {
                    name == MANIFEST_ENTRY -> {
                        val bytes = readBounded(zip, maxTotalBytes - totalBytes)
                        totalBytes += bytes.size
                        manifestText = bytes.toString(Charsets.UTF_8)
                    }
                    name == PREFS_ENTRY -> {
                        val bytes = readBounded(zip, maxTotalBytes - totalBytes)
                        totalBytes += bytes.size
                        parsePrefsRoot(bytes.toString(Charsets.UTF_8))
                    }
                    name.startsWith(FILES_PREFIX) -> {
                        val rel = name.removePrefix(FILES_PREFIX)
                        require(isAllowedBackupRelPath(rel)) { "Unsupported path in backup: $name" }
                        if (rel == "style/wallpaper.toml") {
                            val bytes = readBounded(zip, maxTotalBytes - totalBytes)
                            totalBytes += bytes.size
                            wallpaperToml = bytes.toString(Charsets.UTF_8)
                        } else {
                            totalBytes += skipBounded(zip, maxTotalBytes - totalBytes)
                        }
                        fileCount++
                    }
                    else -> throw IllegalArgumentException("Unexpected entry in backup: $name")
                }
            }
        }

        val manifest = parseManifest(manifestText)
        val stores = manifest.optJSONArray("prefs")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } } }.orEmpty()
        return BackupSummary(
            version = manifest.getInt("version"),
            app = manifest.optString("app", APP_ID),
            packageName = manifest.optString("packageName", ""),
            versionName = manifest.optString("versionName", ""),
            createdAt = manifest.optLong("createdAt", 0L),
            fileCount = fileCount,
            prefStores = stores,
            hasLocalWallpaperFolders = wallpaperToml?.contains("content://") == true,
        )
    }

    suspend fun restore(
        filesDir: File,
        prefsProvider: (String) -> SharedPreferences,
        input: InputStream,
        seededKeys: Set<String> = emptySet(),
        beforeApply: suspend () -> Unit = {},
        maxEntries: Int = MAX_ENTRIES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
    ): RestoreResult {
        filesDir.mkdirs()
        val staging = File(filesDir, ".backup-staging-${System.nanoTime()}")
        staging.mkdirs()
        val stagingCanonical = staging.canonicalFile
        try {
            var manifestText: String? = null
            var prefsText: String? = null
            var wallpaperToml: String? = null
            val stagedRelPaths = ArrayList<String>()
            var entries = 0
            var totalBytes = 0L

            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    require(entries <= maxEntries) { "Backup archive has too many entries" }
                    if (entry.isDirectory) continue
                    val name = entry.name
                    when {
                        name == MANIFEST_ENTRY -> {
                            val bytes = readBounded(zip, maxTotalBytes - totalBytes)
                            totalBytes += bytes.size
                            manifestText = bytes.toString(Charsets.UTF_8)
                        }
                        name == PREFS_ENTRY -> {
                            val bytes = readBounded(zip, maxTotalBytes - totalBytes)
                            totalBytes += bytes.size
                            prefsText = bytes.toString(Charsets.UTF_8)
                        }
                        name.startsWith(FILES_PREFIX) -> {
                            val rel = name.removePrefix(FILES_PREFIX)
                            require(isAllowedBackupRelPath(rel)) { "Unsupported path in backup: $name" }
                            val dest = File(staging, rel).canonicalFile
                            require(dest.path.startsWith(stagingCanonical.path + File.separator)) { "Unsafe path in backup: $name" }
                            val bytes = readBounded(zip, maxTotalBytes - totalBytes)
                            totalBytes += bytes.size
                            if (rel == "style/wallpaper.toml") wallpaperToml = bytes.toString(Charsets.UTF_8)
                            dest.parentFile?.mkdirs()
                            dest.writeBytes(bytes)
                            stagedRelPaths += rel
                        }
                        else -> throw IllegalArgumentException("Unexpected entry in backup: $name")
                    }
                }
            }

            val manifest = parseManifest(manifestText)
            val parsedPrefs = prefsText?.let(::parsePrefsRoot) ?: JSONObject()

            // Validation succeeded completely; pause live writers before applying to disk.
            beforeApply()

            clearManagedRestoreTargets(filesDir)

            val filesCanonical = filesDir.canonicalFile
            for (rel in stagedRelPaths) {
                val src = File(staging, rel)
                val dst = File(filesDir, rel).canonicalFile
                require(dst.path.startsWith(filesCanonical.path + File.separator)) { "Unsafe target path: $rel" }
                writeAtomically(dst, src.readBytes())
            }

            if ("home/layout.toml" in stagedRelPaths && seededKeys.isNotEmpty()) {
                preserveAbsentSeededWidgets(filesDir, stagedRelPaths.toSet(), seededKeys)
            }

            val prefsRestored = applyPrefs(prefsProvider, parsedPrefs)
            val stores = manifest.optJSONArray("prefs")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } } }.orEmpty()
            val summary =
                BackupSummary(
                    version = manifest.getInt("version"),
                    app = manifest.optString("app", APP_ID),
                    packageName = manifest.optString("packageName", ""),
                    versionName = manifest.optString("versionName", ""),
                    createdAt = manifest.optLong("createdAt", 0L),
                    fileCount = stagedRelPaths.size,
                    prefStores = stores,
                    hasLocalWallpaperFolders = wallpaperToml?.contains("content://") == true,
                )
            return RestoreResult(summary = summary, filesRestored = stagedRelPaths.size, prefsRestored = prefsRestored)
        } finally {
            LauncherData.deleteTree(staging)
        }
    }

    internal fun collectBackupFiles(filesDir: File): List<Pair<String, File>> {
        val out = ArrayList<Pair<String, File>>()

        fun addFile(rel: String, file: File) {
            if (!file.isFile || Files.isSymbolicLink(file.toPath())) return
            if (isAllowedBackupRelPath(rel)) out += rel to file
        }

        fun addDirFlat(dirName: String) {
            val dir = File(filesDir, dirName)
            if (!dir.isDirectory || Files.isSymbolicLink(dir.toPath())) return
            for (child in dir.listFiles().orEmpty().sortedBy { it.name }) {
                addFile("$dirName/${child.name}", child)
            }
        }

        fun addDirRecursive(dirName: String) {
            val dir = File(filesDir, dirName)
            if (!dir.isDirectory || Files.isSymbolicLink(dir.toPath())) return
            val rootPath = dir.toPath()
            dir.walkTopDown()
                .onEnter { d -> !Files.isSymbolicLink(d.toPath()) && (d == dir || !d.name.startsWith(".")) }
                .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
                .sortedBy { rootPath.relativize(it.toPath()).toString() }
                .forEach { file ->
                    val sub = rootPath.relativize(file.toPath()).toString().replace('\\', '/')
                    addFile("$dirName/$sub", file)
                }
        }

        addFile(LauncherData.LAUNCHER_MANIFEST, File(filesDir, LauncherData.LAUNCHER_MANIFEST))
        addDirFlat("style")
        addDirFlat("home")
        addDirFlat("icons")
        addDirFlat("widgets")
        addDirFlat("widget-state")
        addDirRecursive("themes")
        addDirRecursive("backgrounds")

        return out
    }

    internal fun isAllowedBackupRelPath(rel: String): Boolean {
        if (rel.isEmpty() || rel.startsWith("/") || rel.contains('\\') || rel.contains('\u0000')) return false
        val parts = rel.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return false
        if (rel == LauncherData.LAUNCHER_MANIFEST) return true
        val top = parts[0]
        return when (top) {
            "style" -> parts.size == 2 && parts[1] !in setOf("defaults.toml", "errors.txt") && !parts[1].startsWith(".")
            "home" -> parts.size == 2 && parts[1] != "errors.txt" && !parts[1].startsWith(".")
            "icons" -> parts.size == 2 && !parts[1].startsWith(".")
            "widgets" ->
                parts.size == 2 &&
                    parts[1] !in EXCLUDED_STOCK_WIDGETS &&
                    (
                        (parts[1].endsWith(".owl") && !parts[1].startsWith(".")) ||
                            (parts[1].startsWith(".market") && parts[1].endsWith(".json"))
                    )
            "widget-state" -> parts.size == 2 && parts[1].endsWith(".json") && !parts[1].startsWith(".")
            "themes", "backgrounds" -> parts.size >= 2 && parts.drop(1).none { it.startsWith(".") }
            else -> false
        }
    }

    private fun clearManagedRestoreTargets(filesDir: File) {
        fun deleteMatchingFlat(dirName: String) {
            val dir = File(filesDir, dirName)
            if (!dir.isDirectory) return
            for (child in dir.listFiles().orEmpty()) {
                if (child.isFile && isAllowedBackupRelPath("$dirName/${child.name}")) child.delete()
            }
        }
        File(filesDir, LauncherData.LAUNCHER_MANIFEST).delete()
        deleteMatchingFlat("style")
        deleteMatchingFlat("home")
        deleteMatchingFlat("icons")
        deleteMatchingFlat("widgets")
        deleteMatchingFlat("widget-state")
        LauncherData.deleteTree(File(filesDir, "themes"))
        LauncherData.deleteTree(File(filesDir, "backgrounds"))
        // Remove stale compile/error/preview caches so restored widgets recompile cleanly.
        LauncherData.deleteTree(File(filesDir, "widgets/.errors"))
        LauncherData.deleteTree(File(filesDir, "widgets/.check"))
        LauncherData.deleteTree(File(filesDir, "widgets/.preview"))
    }

    /**
     * Marks APK-seeded widget files absent from a restored backup as recorded in `launcher-managed.json`,
     * preventing [dev.omalauncher.upgrade.Provisioner] from injecting new default tiles/faces onto a restored home.
     */
    private fun preserveAbsentSeededWidgets(
        filesDir: File,
        restoredRelPaths: Set<String>,
        seededKeys: Set<String>,
    ) {
        val manifest = File(filesDir, LauncherData.LAUNCHER_MANIFEST)
        val recorded =
            Versioned.readFile(manifest, MANAGED_VERSION)
                ?.let { json -> json.keys().asSequence().associateWith { json.getString(it) }.toMutableMap() }
                ?: LinkedHashMap()
        var changed = false
        for (key in seededKeys) {
            if (key.startsWith("widgets/") && key.endsWith(".owl") && key !in restoredRelPaths && key !in recorded) {
                recorded[key] = "restored-absent"
                changed = true
            }
        }
        if (changed) Versioned.writeFile(manifest, MANAGED_VERSION, JSONObject(recorded as Map<*, *>))
    }

    private fun encodePrefs(prefsProvider: (String) -> SharedPreferences): Triple<JSONObject, List<String>, Int> {
        val storesObj = JSONObject()
        val includedStores = ArrayList<String>()
        var totalEntries = 0
        for (store in PREF_STORES) {
            val all = prefsProvider(store).all
            val entriesObj = JSONObject()
            for ((key, value) in all.toSortedMap()) {
                if (store == "launcher" && key !in LAUNCHER_PREF_KEYS) continue
                val encoded = encodePrefValue(value) ?: continue
                entriesObj.put(key, encoded)
                totalEntries++
            }
            if (entriesObj.length() > 0) {
                storesObj.put(store, entriesObj)
                includedStores += store
            }
        }
        val root = JSONObject().put("version", FORMAT_VERSION).put("stores", storesObj)
        return Triple(root, includedStores, totalEntries)
    }

    private fun encodePrefValue(value: Any?): JSONObject? =
        when (value) {
            is String -> JSONObject().put("type", "string").put("value", value)
            is Boolean -> JSONObject().put("type", "boolean").put("value", value)
            is Int -> JSONObject().put("type", "int").put("value", value)
            is Long -> JSONObject().put("type", "long").put("value", value)
            is Float -> JSONObject().put("type", "float").put("value", value.toDouble())
            is Set<*> -> {
                val arr = JSONArray()
                value.filterIsInstance<String>().sorted().forEach(arr::put)
                JSONObject().put("type", "stringSet").put("value", arr)
            }
            else -> null
        }

    private fun parseManifest(text: String?): JSONObject {
        require(!text.isNullOrBlank()) { "Backup archive is missing manifest.json" }
        val json = runCatching { JSONObject(text) }.getOrElse { throw IllegalArgumentException("Invalid manifest.json in backup", it) }
        val version = json.optInt("version", -1)
        require(version in 1..FORMAT_VERSION) { "Unsupported backup version: $version" }
        return json
    }

    private fun parsePrefsRoot(text: String): JSONObject {
        val json = runCatching { JSONObject(text) }.getOrElse { throw IllegalArgumentException("Invalid prefs.json in backup", it) }
        val version = json.optInt("version", -1)
        require(version in 1..FORMAT_VERSION) { "Unsupported preferences backup version: $version" }
        return json.optJSONObject("stores") ?: JSONObject()
    }

    private fun applyPrefs(
        prefsProvider: (String) -> SharedPreferences,
        stores: JSONObject,
    ): Int {
        var count = 0
        for (store in PREF_STORES) {
            val prefs = prefsProvider(store)
            val editor = prefs.edit()
            if (store == "launcher") {
                for (k in LAUNCHER_PREF_KEYS) editor.remove(k)
            } else {
                editor.clear()
            }
            val entries = stores.optJSONObject(store)
            if (entries != null) {
                for (key in entries.keys()) {
                    if (store == "launcher" && key !in LAUNCHER_PREF_KEYS) continue
                    val entry = entries.optJSONObject(key) ?: continue
                    when (entry.optString("type")) {
                        "string" -> {
                            editor.putString(key, entry.getString("value"))
                            count++
                        }
                        "boolean" -> {
                            editor.putBoolean(key, entry.getBoolean("value"))
                            count++
                        }
                        "int" -> {
                            editor.putInt(key, entry.getInt("value"))
                            count++
                        }
                        "long" -> {
                            editor.putLong(key, entry.getLong("value"))
                            count++
                        }
                        "float" -> {
                            editor.putFloat(key, entry.getDouble("value").toFloat())
                            count++
                        }
                        "stringSet" -> {
                            val arr = entry.optJSONArray("value") ?: JSONArray()
                            val set = LinkedHashSet<String>()
                            for (i in 0 until arr.length()) set += arr.getString(i)
                            editor.putStringSet(key, set)
                            count++
                        }
                    }
                }
            }
            check(editor.commit()) { "Failed to commit preferences for $store" }
        }
        return count
    }

    private fun writeZipBytes(
        zip: ZipOutputStream,
        name: String,
        bytes: ByteArray,
    ) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun writeZipFile(
        zip: ZipOutputStream,
        name: String,
        file: File,
    ) {
        zip.putNextEntry(ZipEntry(name))
        file.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun readBounded(
        input: InputStream,
        remaining: Long,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var readTotal = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            readTotal += n
            require(readTotal <= remaining) { "Backup archive exceeds maximum allowed size" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun skipBounded(
        input: InputStream,
        remaining: Long,
    ): Long {
        val buf = ByteArray(8192)
        var readTotal = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            readTotal += n
            require(readTotal <= remaining) { "Backup archive exceeds maximum allowed size" }
        }
        return readTotal
    }

    private class CountingOutputStream(
        private val target: OutputStream,
    ) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            target.write(b)
            count++
        }

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            target.write(b, off, len)
            count += len
        }

        override fun flush() = target.flush()

        override fun close() = target.close()
    }
}
