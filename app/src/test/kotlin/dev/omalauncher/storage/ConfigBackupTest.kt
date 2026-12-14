package dev.omalauncher.storage

import android.content.SharedPreferences
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.ManagedFiles
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ConfigBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun roundTripsConfigFilesAndTypedPreferencesWhileExcludingCachesAndSecrets() = runBlocking {
        val srcFiles = tmp.newFolder("src-files")
        write(srcFiles, "style/style.toml", "version = 1\ntheme = \"vantablack\"\n")
        write(srcFiles, "style/wallpaper.toml", "[local]\nfolders = [\"content://com.android.externalstorage.documents/tree/primary%3ADCIM\"]\n")
        write(srcFiles, "style/defaults.toml", "# generated defaults")
        write(srcFiles, "style/errors.txt", "stale error")
        write(srcFiles, "home/layout.toml", "version = 1\ncolumns = 6\n")
        write(srcFiles, "home/live-tiles.json", """{"v":1,"data":{}}""")
        write(srcFiles, "home/app-overrides.json", """{"v":1,"data":{"a:wechat":{"label":"WX"}}}""")
        write(srcFiles, "home/errors.txt", "stale layout error")
        write(srcFiles, "icons/custom.png", "PNG-BYTES")
        write(srcFiles, "widgets/15-china-weather.owl", "widget \"china weather\" {}")
        write(srcFiles, "widgets/.market.json", """{"installed":[]}""")
        write(srcFiles, "widgets/.stock-drawer.owl", "panel \"drawer\" {}")
        write(srcFiles, "widgets/.errors/x.txt", "err")
        write(srcFiles, "widgets/docs/readme.md", "doc")
        write(srcFiles, "widget-state/15-china-weather.owl.json", """{"city":"Nanjing"}""")
        write(srcFiles, "widget-state/15-china-weather.owl.secret", "encrypted-secret")
        write(srcFiles, "themes/my-theme/colors.toml", "accent = \"#ffffff\"\n")
        write(srcFiles, "backgrounds/my-theme/bg.jpg", "JPG-BYTES")
        write(srcFiles, "omarchy/themes/big.png", "CACHE")
        write(srcFiles, "wallpaper/images/cached.jpg", "CACHE")
        write(srcFiles, "voip-calls.json", """[{"number":"123"}]""")
        Versioned.writeFile(File(srcFiles, LauncherData.LAUNCHER_MANIFEST), 1, JSONObject(mapOf("widgets/10-today.owl" to "sha1")))

        val srcPrefs = FakePrefsStore()
        srcPrefs["launcher"].edit()
            .putBoolean("setup_done", true)
            .putInt("strip_height_px", 224)
            .putString("home_layout_written", "abc123")
            .putString("ignored_internal_key", "skip-me")
            .commit()
        srcPrefs["shortcuts"].edit().putString("items", """[{"key":"a:wechat"}]""").commit()
        srcPrefs["widget_grid"].edit().putString("layout", """{"columns":6}""").commit()
        srcPrefs["app_usage"].edit()
            .putLong("last_used", 1234567890123L)
            .putFloat("score", 4.5f)
            .putStringSet("tags", setOf("work", "chat"))
            .commit()
        srcPrefs["calls"].edit().putBoolean("kept", true).commit()

        val archive = ByteArrayOutputStream()
        val exported =
            ConfigBackup.export(
                filesDir = srcFiles,
                prefsProvider = srcPrefs::get,
                output = archive,
                versionName = "1.19.0-s1",
                packageName = "dev.omalauncher.lite",
                nowMillis = 1797181200000L,
            )
        assertTrue(exported.bytesWritten > 0)
        assertEquals(12, exported.fileCount)

        val summary = ConfigBackup.inspect(ByteArrayInputStream(archive.toByteArray()))
        assertEquals(ConfigBackup.FORMAT_VERSION, summary.version)
        assertEquals("1.19.0-s1", summary.versionName)
        assertEquals("dev.omalauncher.lite", summary.packageName)
        assertEquals(12, summary.fileCount)
        assertTrue(summary.hasLocalWallpaperFolders)

        val dstFiles = tmp.newFolder("dst-files")
        write(dstFiles, "widgets/old-stale.owl", "widget \"stale\" {}")
        write(dstFiles, "omarchy/keep-cache.txt", "keep")
        val dstPrefs = FakePrefsStore()
        dstPrefs["launcher"].edit().putString("unrelated_local_flag", "keep-local").commit()

        var beforeApplied = false
        val restored =
            ConfigBackup.restore(
                filesDir = dstFiles,
                prefsProvider = dstPrefs::get,
                input = ByteArrayInputStream(archive.toByteArray()),
                seededKeys = setOf("widgets/10-today.owl", "widgets/70-wp-applist.owl"),
                beforeApply = { beforeApplied = true },
            )
        assertTrue(beforeApplied)
        assertEquals(12, restored.filesRestored)

        // Restored files present and identical
        assertEquals("version = 1\ntheme = \"vantablack\"\n", File(dstFiles, "style/style.toml").readText())
        assertEquals("PNG-BYTES", File(dstFiles, "icons/custom.png").readText())
        assertEquals("""{"city":"Nanjing"}""", File(dstFiles, "widget-state/15-china-weather.owl.json").readText())
        assertEquals("""{"installed":[]}""", File(dstFiles, "widgets/.market.json").readText())
        assertEquals("JPG-BYTES", File(dstFiles, "backgrounds/my-theme/bg.jpg").readText())

        // Stale user files removed, unrelated caches kept, excluded files absent
        assertFalse(File(dstFiles, "widgets/old-stale.owl").exists())
        assertTrue(File(dstFiles, "omarchy/keep-cache.txt").exists())
        assertFalse(File(dstFiles, "widget-state/15-china-weather.owl.secret").exists())
        assertFalse(File(dstFiles, "voip-calls.json").exists())
        assertFalse(File(dstFiles, "style/defaults.toml").exists())
        assertFalse(File(dstFiles, "widgets/.stock-drawer.owl").exists())

        // Typed preferences restored faithfully
        assertTrue(dstPrefs["launcher"].getBoolean("setup_done", false))
        assertEquals(224, dstPrefs["launcher"].getInt("strip_height_px", 0))
        assertEquals("abc123", dstPrefs["launcher"].getString("home_layout_written", null))
        assertFalse(dstPrefs["launcher"].contains("ignored_internal_key"))
        assertEquals("keep-local", dstPrefs["launcher"].getString("unrelated_local_flag", null))
        assertEquals("""[{"key":"a:wechat"}]""", dstPrefs["shortcuts"].getString("items", null))
        assertEquals(1234567890123L, dstPrefs["app_usage"].getLong("last_used", 0L))
        assertEquals(4.5f, dstPrefs["app_usage"].getFloat("score", 0f), 0.0001f)
        assertEquals(setOf("work", "chat"), dstPrefs["app_usage"].getStringSet("tags", emptySet()))
        assertFalse(dstPrefs["calls"].contains("kept"))

        // Absent APK-seeded default widgets are NOT re-injected by ManagedFiles.sync() after restore
        val managed = ManagedFiles(dstFiles, File(dstFiles, LauncherData.LAUNCHER_MANIFEST))
        managed.sync(
            listOf(
                Managed.text(File(dstFiles, "widgets/10-today.owl"), Policy.Seeded) { "today" },
                Managed.text(File(dstFiles, "widgets/70-wp-applist.owl"), Policy.Seeded) { "wp" },
            ),
        )
        assertFalse(File(dstFiles, "widgets/10-today.owl").exists())
        assertFalse(File(dstFiles, "widgets/70-wp-applist.owl").exists())
    }

    @Test fun rejectsZipSlipDisallowedPathsAndFutureVersionWithoutModifyingLiveData() = runBlocking {
        val dstFiles = tmp.newFolder("safe-files")
        write(dstFiles, "style/style.toml", "original = true\n")
        val dstPrefs = FakePrefsStore()
        dstPrefs["shortcuts"].edit().putString("items", "keep").commit()

        val manifestOk = """{"version":1,"app":"omalauncher-lite","versionName":"1.19.0-s1","files":1,"prefs":[]}"""
        val badArchives =
            listOf(
                zipOf("manifest.json" to manifestOk, "files/../../escape.txt" to "evil"),
                zipOf("manifest.json" to manifestOk, "files/style/../evil.txt" to "evil"),
                zipOf("manifest.json" to manifestOk, "files/widget-state/x.secret" to "secret"),
                zipOf("manifest.json" to manifestOk, "files/omarchy/x.png" to "disallowed"),
                zipOf("manifest.json" to """{"version":99}"""),
                zipOf("prefs.json" to """{"version":1,"stores":{}}"""),
            )

        for (bytes in badArchives) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    ConfigBackup.restore(
                        filesDir = dstFiles,
                        prefsProvider = dstPrefs::get,
                        input = ByteArrayInputStream(bytes),
                    )
                }
            }
        }

        // Live data untouched after rejected restores
        assertEquals("original = true\n", File(dstFiles, "style/style.toml").readText())
        assertEquals("keep", dstPrefs["shortcuts"].getString("items", null))
    }

    @Test fun rejectsArchivesExceedingByteLimit() {
        val manifestOk = """{"version":1,"app":"omalauncher-lite","versionName":"1.19.0-s1","files":1,"prefs":[]}"""
        val bytes = zipOf("manifest.json" to manifestOk, "files/style/style.toml" to "a".repeat(2048))
        assertThrows(IllegalArgumentException::class.java) {
            ConfigBackup.inspect(ByteArrayInputStream(bytes), maxTotalBytes = 512)
        }
    }

    private fun write(root: File, rel: String, content: String) {
        val file = File(root, rel)
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private class FakePrefsStore {
        private val stores = HashMap<String, FakeSharedPreferences>()

        operator fun get(name: String): SharedPreferences = stores.getOrPut(name) { FakeSharedPreferences() }
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)

        override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = (map[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue

        override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue

        override fun contains(key: String) = key in map

        override fun edit(): SharedPreferences.Editor =
            object : SharedPreferences.Editor {
                private var cleared = false
                private val pending = LinkedHashMap<String, Any?>()
                private val removed = HashSet<String>()

                override fun putString(key: String, value: String?) = apply { pending[key] = value }

                override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values?.toSet() }

                override fun putInt(key: String, value: Int) = apply { pending[key] = value }

                override fun putLong(key: String, value: Long) = apply { pending[key] = value }

                override fun putFloat(key: String, value: Float) = apply { pending[key] = value }

                override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }

                override fun remove(key: String) = apply {
                    removed += key
                    pending.remove(key)
                }

                override fun clear() = apply {
                    cleared = true
                    pending.clear()
                    removed.clear()
                }

                override fun commit(): Boolean {
                    if (cleared) map.clear()
                    for (k in removed) map.remove(k)
                    for ((k, v) in pending) if (v == null) map.remove(k) else map[k] = v
                    return true
                }

                override fun apply() {
                    commit()
                }
            }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
