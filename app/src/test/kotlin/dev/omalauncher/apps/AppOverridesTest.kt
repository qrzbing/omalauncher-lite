package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppOverridesTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun persistsLabelsAndAllIconOverrideKinds() {
        val file = File(temp.root, "app-overrides.json")
        val icons = File(temp.root, "icons").apply { mkdirs() }
        val store = AppOverrides(file, icons)

        store.setLabel("pkg.a/.Main", "  Chat  ")
        store.setIcon("pkg.a/.Main", IconOverride.System)
        store.setIcon("pkg.b/.Main", IconOverride.Pack("com.donnnno.arcticons"))
        store.setIcon("pkg.c/.Main", IconOverride.PackDrawable("com.donnnno.arcticons", "wechat"))
        store.setIcon("pkg.d/.Main", IconOverride.ImageFile("icon-1.png"))

        val reloaded = AppOverrides(file, icons)
        assertEquals("Chat", reloaded.labelOf("pkg.a/.Main"))
        assertEquals(IconOverride.System, reloaded.iconOf("pkg.a/.Main"))
        assertEquals(IconOverride.Pack("com.donnnno.arcticons"), reloaded.iconOf("pkg.b/.Main"))
        assertEquals(IconOverride.PackDrawable("com.donnnno.arcticons", "wechat"), reloaded.iconOf("pkg.c/.Main"))
        assertEquals(IconOverride.ImageFile("icon-1.png"), reloaded.iconOf("pkg.d/.Main"))
    }

    @Test
    fun removesEmptyEntriesAndCleansUpUnusedImageFiles() {
        val file = File(temp.root, "app-overrides.json")
        val icons = File(temp.root, "icons").apply { mkdirs() }
        val first = File(icons, "icon-a.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val second = File(icons, "icon-b.png").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val store = AppOverrides(file, icons)
        val changed = mutableListOf<String>()
        store.onChanged = { changed += it }

        store.setIcon("pkg.a/.Main", IconOverride.ImageFile("icon-a.png"))
        assertTrue(first.exists())

        store.setIcon("pkg.a/.Main", IconOverride.ImageFile("icon-b.png"))
        assertFalse(first.exists())
        assertTrue(second.exists())

        store.setLabel("pkg.a/.Main", "   ")
        store.reset("pkg.a/.Main")
        assertFalse(second.exists())
        assertNull(store["pkg.a/.Main"])
        assertEquals(listOf("pkg.a/.Main", "pkg.a/.Main", "pkg.a/.Main"), changed)
    }

    @Test
    fun rejectsUnsafeImageFileNames() {
        assertFalse(IconOverride.isSafeFileName("../secret.png"))
        assertFalse(IconOverride.isSafeFileName("sub/icon.png"))
        assertFalse(IconOverride.isSafeFileName(".."))
        assertFalse(IconOverride.isSafeFileName(""))
        assertTrue(IconOverride.isSafeFileName("icon-123.png"))
    }

    @Test
    fun buildsSearchAliasesAndIconStamps() {
        assertNull(appSearchAlias("WeChat", "WeChat", profile = null, clone = false))
        assertEquals("WeChat", appSearchAlias("Chat", "WeChat", profile = null, clone = false))
        assertEquals("WeChat work", appSearchAlias("WeChat", "WeChat", profile = 10L, clone = false))
        assertEquals("WeChat Chat clone", appSearchAlias("Chat", "WeChat", profile = 11L, clone = true))

        assertEquals("global:com.donnnno.arcticons", iconStamp(null, "com.donnnno.arcticons"))
        assertEquals("system", iconStamp(IconOverride.System, "com.donnnno.arcticons"))
        assertEquals("pack:app.lawnchair.lawnicons", iconStamp(IconOverride.Pack("app.lawnchair.lawnicons"), null))
        assertEquals("drawable:com.donnnno.arcticons/wechat", iconStamp(IconOverride.PackDrawable("com.donnnno.arcticons", "wechat"), null))
        assertEquals("file:icon-1.png", iconStamp(IconOverride.ImageFile("icon-1.png"), null))
    }
}
