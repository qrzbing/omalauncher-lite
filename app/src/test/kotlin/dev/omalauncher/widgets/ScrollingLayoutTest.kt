package dev.omalauncher.widgets

import android.content.ContextWrapper
import android.content.SharedPreferences
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.io.File

class ScrollingLayoutTest {
    private fun item(key: String, page: Int = 1) = Shortcut(key, page, key)

    @Test fun fillsGapsThenExtendsWithoutMovingOtherTiles() {
        val layout = WidgetLayout(Prefs())
        val items = (0..4).map { item("tile$it") }
        layout.set(items[0].key, Cell(0, 0, 1, 1))
        layout.set(items[1].key, Cell(0, 1, 1, 1))
        layout.scroll(true, mapOf(Screen.MAIN to items))
        assertTrue(layout.place(items, 2, 2).isEmpty())
        assertEquals(Cell(1, 0, 1, 1), layout.cell("tile2"))
        assertEquals(Cell(1, 1, 1, 1), layout.cell("tile3"))
        assertEquals(Cell(0, 2, 1, 1), layout.cell("tile4"))
        layout.scroll(false, emptyMap())
        assertEquals(Cell(0, 1, 1, 1), layout.cell("tile1"))
        assertEquals(listOf(items[4]), layout.place(items, 2, 2))
    }

    @Test fun reloadsBothModesAndMigratesTheOriginalLayout() {
        val prefs = Prefs()
        prefs.values["widget_grid"] = hashMapOf("layout" to Versioned.write(1, JSONObject("""{"columns":6,"cells":{"a":{"x":1,"y":2,"w":2,"h":3}},"pages":{"a":2}}""")))
        val layout = WidgetLayout(prefs)
        val original = Cell(1, 2, 2, 3)
        assertEquals(original, layout.cell("a"))
        layout.scroll(true, mapOf(Screen.MAIN to listOf(item("a", 2))))
        layout.set("a", Cell(0, 20, 2, 3))
        layout.setPage("a", 3)
        val restored = WidgetLayout(prefs)
        assertEquals(original, restored.cell("a"))
        assertEquals(2, restored.page("a"))
        restored.scroll(true, emptyMap())
        assertEquals(Cell(0, 20, 2, 3), restored.cell("a"))
        assertEquals(3, restored.page("a"))
        restored.scroll(false, emptyMap())
        assertEquals(original, restored.cell("a"))
    }

    @Test fun screenLayoutsAndDeletedItemsStayConsistentAcrossModes() {
        val layout = WidgetLayout(Prefs())
        layout.set("a", Cell(0, 0, 1, 1))
        layout.set("a", Cell(1, 2, 1, 1), Screen.COVER)
        layout.scroll(true, emptyMap())
        layout.set("a", Cell(2, 20, 1, 1), Screen.COVER)
        layout.scroll(false, emptyMap())
        assertEquals(Cell(1, 2, 1, 1), layout.cell("a", Screen.COVER))
        layout.remove("a")
        layout.scroll(true, emptyMap())
        assertNull(layout.cell("a"))
        assertNull(layout.cell("a", Screen.COVER))
    }

    @Test fun firstEnablingScrollDoesNotMarkUnseenScreensAsAlreadyArranged() {
        val layout = WidgetLayout(Prefs())
        layout.scroll(true, Screen.entries.associateWith { listOf(item("a")) })
        assertTrue(layout.has(Screen.MAIN))
        assertFalse(layout.has(Screen.COVER))
        assertFalse(layout.has(Screen.UNFOLDED))
    }

    @Test fun movingAppsInLongModeDoesNotMoveTheirOneScreenPositions() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val shortcuts = Shortcuts(prefs, layout)
        shortcuts.replace(listOf(Shortcut("a", 2, "a")), emptyList())
        layout.scroll(true, mapOf(Screen.MAIN to shortcuts.onGrid()))
        shortcuts.move("a", 4)
        assertEquals(4, shortcuts.onGrid().single().page)
        assertEquals(2, shortcuts.items.single().page)
        layout.scroll(false, emptyMap())
        assertEquals(2, shortcuts.onGrid().single().page)
        layout.scroll(true, emptyMap())
        assertEquals(4, shortcuts.onGrid().single().page)
    }

    @Test fun pinningInLongModeKeepsTheOneScreenArrangementAndPersistsTheNewPlacementRequest() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val shortcuts = Shortcuts(prefs, layout)
        shortcuts.replace(listOf(Shortcut("owl:a.owl", 2, "a", owl = "a.owl")), emptyList())
        val original = Cell(0, 1, 1, 1)
        layout.set("owl:a.owl", original)
        layout.scroll(true, mapOf(Screen.MAIN to shortcuts.onGrid()))
        shortcuts.addOwl(WidgetSpec(File("a.owl"), "a", 1, 0, null), 5)
        shortcuts.addOwl(WidgetSpec(File("b.owl"), "b", 1, 0, null), 3)
        assertEquals(listOf(5, 3), shortcuts.onGrid().map { it.page })
        val restored = WidgetLayout(prefs)
        restored.scroll(true, emptyMap())
        assertNull(restored.cell("owl:a.owl"))
        assertEquals(5, restored.page("owl:a.owl"))
        layout.scroll(false, emptyMap())
        assertEquals(listOf(2, 1), shortcuts.onGrid().map { it.page })
        assertEquals(original, layout.cell("owl:a.owl"))
    }

    @Test fun newAppsRemainAvailableAndFileEditsOnlyMoveTheActiveMode() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val shortcuts = Shortcuts(prefs, layout)
        shortcuts.replace(listOf(Shortcut("a", 2, "a")), emptyList())
        layout.scroll(true, mapOf(Screen.MAIN to shortcuts.onGrid()))
        shortcuts.replace(listOf(Shortcut("a", 3, "a"), Shortcut("b", 4, "b")), emptyList())
        assertEquals(listOf(3, 4), shortcuts.onGrid().map { it.page })
        layout.scroll(false, emptyMap())
        assertEquals(listOf(2, 1), shortcuts.onGrid().map { it.page })
        layout.scroll(true, emptyMap())
        shortcuts.remove("a")
        layout.scroll(false, emptyMap())
        assertEquals(listOf("b"), shortcuts.onGrid().map { it.key })
        assertNull(layout.cell("a"))
    }

    @Test fun foldersInheritTheirFirstAppsPositionInBothModes() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val shortcuts = Shortcuts(prefs, layout)
        shortcuts.replace(listOf(Shortcut("a", 1, "a"), Shortcut("b", 1, "b")), emptyList())
        layout.set("b", Cell(2, 1, 1, 1))
        layout.scroll(true, mapOf(Screen.MAIN to shortcuts.onGrid()))
        layout.set("b", Cell(3, 15, 1, 1))
        val folder = shortcuts.group(shortcuts.items[0], shortcuts.items[1])!!
        assertEquals(Cell(3, 15, 1, 1), layout.cell(folder))
        layout.scroll(false, emptyMap())
        assertEquals(Cell(2, 1, 1, 1), layout.cell(folder))
        shortcuts.remove("a")
        assertEquals(Cell(2, 1, 1, 1), layout.cell("b"))
        layout.scroll(true, emptyMap())
        assertEquals(Cell(3, 15, 1, 1), layout.cell("b"))
    }

    /** Android's interfaces backed by memory, so these exercise persistence without an emulator. */
    private class Prefs : ContextWrapper(null) {
        val values = HashMap<String, HashMap<String, Any>>()
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val data = values.getOrPut(name) { HashMap() }
            val edit = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
                when (method.name) {
                    "putString", "putInt" -> proxy.also { data[args!![0] as String] = args[1]!! }
                    "remove" -> proxy.also { data.remove(args!![0]) }
                    "clear" -> proxy.also { data.clear() }
                    "commit" -> true
                    else -> null
                }
            }
            return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
                when (method.name) {
                    "getString", "getInt" -> data[args!![0]] ?: args[1]
                    "edit" -> edit
                    else -> null
                }
            } as SharedPreferences
        }
    }
}
