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

    @Test fun appPresetsPersistWithoutChangingOtherCells() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val shortcuts = Shortcuts(prefs, layout)
        shortcuts.replace(listOf(item("a"), item("b")), emptyList())
        layout.set("a", Cell(0, 0, 1, 1))
        layout.set("b", Cell(4, 0, 1, 1))
        layout.place(shortcuts.onGrid(), 6, 4)
        for (size in listOf(2 to 2, 4 to 2, 1 to 1)) {
            assertTrue(layout.resizeApp(shortcuts.onGrid().filterIsInstance<Shortcut>().first(), size, shortcuts.onGrid()))
            val restored = WidgetLayout(prefs)
            assertEquals(Cell(0, 0, size.first, size.second), restored.cell("a"))
            assertEquals(Cell(4, 0, 1, 1), restored.cell("b"))
            assertEquals(size, Shortcuts(prefs, restored).onGrid().first().size)
        }
    }

    @Test fun appResizeRejectsOutOfBoundsOverflowAndUnknownSizes() {
        val layout = WidgetLayout(Prefs())
        val a = item("a")
        val b = item("b")
        val original = Cell(0, 0, 1, 1)
        layout.set("a", original)
        layout.set("b", Cell(1, 1, 1, 3))
        layout.place(listOf(a, b), 6, 4)
        // Pushing b (height 3) below a (2x2) would reach row 5, past the 4-row one-screen grid.
        assertFalse(layout.resizeApp(a, 2 to 2, listOf(a, b)))
        assertFalse(layout.resizeApp(a, 3 to 2, listOf(a)))
        assertEquals(original, layout.cell("a"))
        assertEquals(Cell(1, 1, 1, 3), layout.cell("b"))
        layout.set("a", Cell(5, 0, 1, 1))
        assertFalse(layout.resizeApp(a, 2 to 2, listOf(a)))
        layout.set("a", Cell(0, 3, 1, 1))
        assertFalse(layout.resizeApp(a, 2 to 2, listOf(a)))
        assertEquals(Cell(0, 3, 1, 1), layout.cell("a"))
    }

    @Test fun appResizePushesBlockedTilesDownwardWhenRoomAllows() {
        val layout = WidgetLayout(Prefs())
        val a = item("a")
        val b = item("b")
        val c = item("c")
        val side = item("side")
        layout.set("a", Cell(0, 0, 1, 1))
        layout.set("b", Cell(1, 1, 1, 1))
        layout.set("c", Cell(1, 2, 1, 1))
        layout.set("side", Cell(4, 0, 1, 1))
        layout.place(listOf(a, b, c, side), 6, 4)
        assertTrue(layout.resizeApp(a, 2 to 2, listOf(a, b, c, side)))
        assertEquals(Cell(0, 0, 2, 2), layout.cell("a"))
        assertEquals(Cell(1, 2, 1, 1), layout.cell("b"))
        assertEquals(Cell(1, 3, 1, 1), layout.cell("c"))
        assertEquals(Cell(4, 0, 1, 1), layout.cell("side"))
    }

    @Test fun cornerButtonCyclesThroughAllThreeSizesAndPersistsEachStep() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val a = item("a")
        layout.place(listOf(a), 6, 4)
        for ((w, h) in listOf(2 to 2, 4 to 2, 1 to 1)) {
            assertTrue(layout.cycleAppSize(a, listOf(a)))
            assertEquals(Cell(0, 0, w, h), layout.cell("a"))
            assertEquals(layout.cell("a"), WidgetLayout(prefs).cell("a"))
        }
    }

    @Test fun aBlockedWideSizeDoesNotPreventCyclingBackToSmall() {
        val layout = WidgetLayout(Prefs())
        val a = item("a")
        val b = item("b")
        layout.set("a", Cell(0, 0, 2, 2))
        val blocker = Cell(3, 0, 1, 3)
        layout.set("b", blocker)
        layout.place(listOf(a, b), 6, 4)
        assertTrue(layout.cycleAppSize(a, listOf(a, b)))
        assertEquals(Cell(0, 0, 1, 1), layout.cell("a"))
        assertEquals(blocker, layout.cell("b"))
        layout.set("a", Cell(4, 0, 2, 2))
        assertTrue(layout.cycleAppSize(a, listOf(a, b)))
        assertEquals(Cell(4, 0, 1, 1), layout.cell("a"))
    }

    @Test fun noOtherSizeFitsLeavesTheLayoutUntouched() {
        val layout = WidgetLayout(Prefs())
        val a = item("a")
        val b = item("b")
        layout.set("a", Cell(0, 0, 1, 1))
        layout.set("b", Cell(1, 1, 1, 3))
        layout.place(listOf(a, b), 6, 4)
        var saves = 0
        layout.onSave = { saves++ }
        assertFalse(layout.cycleAppSize(a, listOf(a, b)))
        assertEquals(Cell(0, 0, 1, 1), layout.cell("a"))
        assertEquals(Cell(1, 1, 1, 3), layout.cell("b"))
        assertEquals(0, saves)
    }

    @Test fun pushDownCascadesPreservesOrderAndLeavesUnrelatedColumnsAlone() {
        val start = mapOf(
            "weather" to Cell(0, 0, 4, 3),
            "topIcon" to Cell(0, 3, 1, 1),
            "belowIcon" to Cell(0, 4, 1, 1),
            "sideIcon" to Cell(4, 4, 1, 1),
            "bottomIcon" to Cell(0, 8, 1, 1),
        )
        val pushed = pushDownCells(start, "fetch", Cell(0, 2, 4, 3), cols = 6, maxRows = Int.MAX_VALUE)!!
        assertEquals(Cell(0, 2, 4, 3), pushed["fetch"])
        assertEquals(Cell(0, 5, 4, 3), pushed["weather"])
        assertEquals(Cell(0, 8, 1, 1), pushed["topIcon"])
        assertEquals(Cell(0, 9, 1, 1), pushed["belowIcon"])
        assertEquals(Cell(0, 10, 1, 1), pushed["bottomIcon"])
        assertEquals(Cell(4, 4, 1, 1), pushed["sideIcon"])
        // Single-screen cap rejects a cascade that would push any tile past maxRows.
        assertNull(pushDownCells(start, "fetch", Cell(0, 2, 4, 3), cols = 6, maxRows = 10))
        assertNotNull(pushDownCells(start, "fetch", Cell(0, 2, 4, 3), cols = 6, maxRows = 11))
    }

    @Test fun pushDownPreservesStackedOrderWhenOneTileOverlapsSeveralInTheSameColumn() {
        val start = mapOf(
            "zFirst" to Cell(0, 1, 1, 1),
            "aSecond" to Cell(0, 2, 1, 1),
            "mThird" to Cell(0, 3, 1, 1),
        )
        val pushed = pushDownCells(start, "mover", Cell(0, 0, 2, 4), cols = 6, maxRows = Int.MAX_VALUE)!!
        assertEquals(Cell(0, 4, 1, 1), pushed["zFirst"])
        assertEquals(Cell(0, 5, 1, 1), pushed["aSecond"])
        assertEquals(Cell(0, 6, 1, 1), pushed["mThird"])
    }

    @Test fun appResizeExtendsScrollingPagesAndKeepsModeSizesSeparate() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val a = item("a")
        layout.set("a", Cell(0, 3, 1, 1))
        layout.scroll(true, mapOf(Screen.MAIN to listOf(a)))
        layout.place(listOf(a), 6, 4)
        assertTrue(layout.resizeApp(a, 4 to 2, listOf(a)))
        val restored = WidgetLayout(prefs)
        assertEquals(Cell(0, 3, 1, 1), restored.cell("a"))
        restored.scroll(true, emptyMap())
        assertEquals(Cell(0, 3, 4, 2), restored.cell("a"))
        assertFalse(restored.resizeApp(a.copy(folder = "folder:x"), 2 to 2, listOf(a)))
    }

    @Test fun appCellsReserveTheirFullSizeAndKeepPresetsWhenColumnsChange() {
        val layout = WidgetLayout(Prefs())
        val shortcuts = Shortcuts(Prefs(), layout)
        shortcuts.replace(listOf(item("a"), item("b")), emptyList())
        layout.set("a", Cell(0, 0, 4, 2))
        layout.place(shortcuts.onGrid(), 6, 4)
        assertEquals(Cell(4, 0, 1, 1), layout.cell("b"))
        layout.regrid(4, listOf(shortcuts.onGrid()))
        layout.place(shortcuts.onGrid(), 4, 4)
        assertEquals(Cell(0, 0, 4, 2), layout.cell("a"))
        assertEquals(Cell(0, 2, 1, 1), layout.cell("b"))
    }

    @Test fun groupingLargeAppsKeepsTheFolderSmallAndTheirChosenSizes() {
        val prefs = Prefs()
        val layout = WidgetLayout(prefs)
        val shortcuts = Shortcuts(prefs, layout)
        shortcuts.replace(listOf(item("a"), item("b")), emptyList())
        layout.set("a", Cell(0, 0, 2, 2))
        layout.set("b", Cell(2, 0, 4, 2))
        val apps = shortcuts.onGrid().filterIsInstance<Shortcut>()
        val key = shortcuts.group(apps[0], apps[1])!!
        assertEquals(Cell(2, 0, 1, 1), layout.cell(key))
        assertEquals(mapOf("a" to (2 to 2), "b" to (4 to 2)), (shortcuts.onGrid().single() as Folder).apps.associate { it.key to it.size })
        assertEquals(Cell(0, 0, 2, 2), WidgetLayout(prefs).cell("a"))
    }

    @Test fun upgradingKeepsOldAppsVisuallyOneCellInEveryModeAndScreen() {
        for (version in listOf(1, 2)) {
            val prefs = Prefs()
            val data = JSONObject("""{"cells":{"app:a":{"x":2,"y":3,"w":4,"h":3},"clock.owl":{"x":0,"y":0,"w":2,"h":2}},"cells_cover_scroll":{"shortcut:b":{"x":0,"y":8,"w":3,"h":2}},"scrollSeeded":true}""")
            prefs.values["widget_grid"] = hashMapOf("layout" to Versioned.write(version, data))
            val layout = WidgetLayout(prefs)
            assertEquals(Cell(2, 3, 1, 1), layout.cell("app:a"))
            assertEquals(Cell(0, 0, 2, 2), layout.cell("clock.owl"))
            layout.scroll(true, emptyMap())
            assertEquals(Cell(0, 8, 1, 1), layout.cell("shortcut:b", Screen.COVER))
        }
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
