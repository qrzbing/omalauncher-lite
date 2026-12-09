package dev.omalauncher

import dev.omalauncher.system.AppLanguage
import dev.omalauncher.widgets.lang.MAX_SCENE_TRIANGLES
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SharedValuesTest {
    private val root = File("..").canonicalFile

    private fun text(path: String) = File(root, path).readText()

    private fun shellValue(
        path: String,
        name: String,
    ): String = Regex("""(?m)^$name=(\S+)""").find(text(path))?.groupValues?.get(1) ?: error("$path has no $name=")

    private fun mapKeys(
        path: String,
        name: String,
    ): Set<String> {
        val body = text(path).substringAfter("val $name =").substringBefore("\n            )")
        return Regex(""""([a-z]+)" to """).findAll(body).map { it.groupValues[1] }.toSet()
    }

    private fun wordSet(name: String): Set<String> {
        val line = text("owl/src/main/kotlin/dev/omalauncher/widgets/lang/Schema.kt").lines().first { it.contains("val $name = setOf(") }
        return Regex(""""([a-z]+)"""").findAll(line).map { it.groupValues[1] }.toSet()
    }

    @Test
    fun sceneKernelTakesAsManyTrianglesAsTheKotlin() {
        val c = Regex("""#define MAX_TRIANGLES (\d+)""").find(text("app/src/main/cpp/scene3d.c"))!!.groupValues[1]
        assertEquals("scene3d.c's MAX_TRIANGLES", MAX_SCENE_TRIANGLES.toString(), c)
    }

    @Test
    fun everyOwlWordHasItsAndroidTarget() {
        assertEquals("SystemPanels.PAGES keys and owl's SETTINGS_PAGES", wordSet("SETTINGS_PAGES"), mapKeys("app/src/main/kotlin/dev/omalauncher/widgets/runtime/SystemPanels.kt", "PAGES"))
        assertEquals("Volume.STREAMS keys and owl's VOLUME_STREAMS", wordSet("VOLUME_STREAMS"), mapKeys("app/src/main/kotlin/dev/omalauncher/widgets/runtime/Volume.kt", "STREAMS"))
    }

    @Test
    fun everyLanguageOfferedHasItsStrings() {
        val folders = File(root, "app/src/main/res").list()!!.filter { Regex("values-[a-z]{2}").matches(it) }.map { it.removePrefix("values-") }.toSet()
        val offered = AppLanguage.supported.filter { it != "en" }.map { if (it == "id") "in" else it }.toSet()
        assertEquals("AppLanguage.supported and the res/values-* folders", folders, offered)
    }

    @Test
    fun nativeTestsBuildTheCAsTheAppDoes() {
        val cmake = text("app/src/main/cpp/CMakeLists.txt")
        val hostNative = text("app/src/test/kotlin/dev/omalauncher/HostNative.kt")
        for (target in listOf("scene3d", "pixels")) {
            assertEquals("CMakeLists.txt builds $target without fused multiply-adds", true, Regex("""target_compile_options\($target [^)]*-ffp-contract=off""").containsMatchIn(cmake))
        }
        assertEquals("HostNative builds without fused multiply-adds, as CMakeLists.txt does", true, hostNative.contains("\"-ffp-contract=off\""))
    }

}
