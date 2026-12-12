package dev.omalauncher.widgets

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONObject

data class Cell(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
) {
    val right get() = x + w
    val bottom get() = y + h

    fun overlaps(o: Cell) = x < o.right && o.x < right && y < o.bottom && o.y < bottom

    fun fits(cols: Int, rows: Int, others: List<Cell>) =
        x >= 0 && y >= 0 && w > 0 && h > 0 && right <= cols && bottom <= rows && others.none { it.overlaps(this) }

    fun rescaled(
        from: Int,
        to: Int,
        minWidth: Int = 1,
        resize: Boolean = true,
    ): Cell {
        if (from == to) return this
        val x = x * to / from
        // A tile in layout.toml can start past its own columns, so x can be at or past the new edge.
        val w = if (resize) maxOf((w * to / from).coerceIn(1, (to - x).coerceAtLeast(1)), minWidth.coerceAtMost(to)) else w.coerceIn(1, to)
        return copy(x = x.coerceAtMost(to - w), w = w)
    }
}

const val FACE_PAGE = 0

fun isFacePage(page: Int) = page <= FACE_PAGE

/** A saved layout that doesn't say its columns has this many. */
const val CLASSIC_COLUMNS = 6

/** [key] names it in saved data and in layout.toml's `[cover]` and `[unfolded]` sections. */
enum class Screen(
    val key: String,
    val ownColumns: Boolean = false,
) {
    MAIN("main"),
    COVER("cover"),
    UNFOLDED("unfolded", ownColumns = true),
    ;

    fun fromMain(page: Int) = if (this == UNFOLDED && page >= 1) (page + 1) / 2 else page
}

fun pushDownCells(
    cells: Map<String, Cell>,
    movingKey: String,
    target: Cell,
    cols: Int,
    maxRows: Int,
): Map<String, Cell>? {
    if (target.x < 0 || target.y < 0 || target.w <= 0 || target.h <= 0 || target.right > cols || target.y > maxRows - target.h) return null
    val placed = LinkedHashMap<String, Cell>(cells.size + 1)
    placed[movingKey] = target
    val order = cells.entries.filter { it.key != movingKey }.sortedWith(compareBy({ it.value.y }, { it.value.x }, { it.key }))
    for ((key, original) in order) {
        var cur = original
        while (true) {
            var nextY = -1
            for (b in placed.values) if (b.overlaps(cur) && b.bottom > nextY) nextY = b.bottom
            if (nextY < 0) break
            if (nextY > maxRows - cur.h) return null
            cur = cur.copy(y = nextY)
        }
        placed[key] = cur
    }
    return placed
}

fun seedUnfolded(
    main: List<Triple<String, Int, Cell?>>,
    mainColumns: Int,
    columns: Int,
    fixedSize: (String) -> Boolean = { false },
    minWidth: (String) -> Int,
): Map<String, Pair<Int, Cell?>> {
    val kept = HashMap<Int, MutableList<Cell>>()
    return main.associate { (key, page, cell) ->
        val to = Screen.UNFOLDED.fromMain(page)
        val placed =
            cell
                ?.takeIf { page >= 1 }
                ?.let { if (page % 2 == 0) it.copy(x = it.x + mainColumns) else it }
                ?.rescaled(2 * mainColumns, columns, minWidth(key), resize = !fixedSize(key))
                ?.takeIf { c -> kept[to].orEmpty().none { it.overlaps(c) } }
                ?.also { kept.getOrPut(to) { ArrayList() } += it }
        key to (to to placed)
    }
}

class WidgetLayout(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("widget_grid", Context.MODE_PRIVATE)
    private val cellLayouts = listOf(false, true).associateWith { Screen.entries.associateWith { mutableStateMapOf<String, Cell>() } }
    private val pageLayouts = listOf(false, true).associateWith { Screen.entries.associateWith { java.util.concurrent.ConcurrentHashMap<String, Int>() } }
    private val cellsOf get() = cellLayouts.getValue(scrolling)
    private val pagesOf get() = pageLayouts.getValue(scrolling)

    var scrolling by mutableStateOf(false)
        private set
    private var scrollSeeded = false

    /** Each mode keeps its own arrangement; membership is shared by the widget files and Shortcuts. */
    fun scroll(enabled: Boolean, items: Map<Screen, List<HomeItem>>) {
        if (enabled == scrolling) return
        if (enabled && !scrollSeeded) {
            for (s in Screen.entries) {
                cellLayouts.getValue(true).getValue(s).putAll(cellLayouts.getValue(false).getValue(s))
                pageLayouts.getValue(true).getValue(s).putAll(pageLayouts.getValue(false).getValue(s))
                if (s == Screen.MAIN || has(s)) {
                    for (item in items[s].orEmpty()) pageLayouts.getValue(true).getValue(s)[item.key] = item.page
                }
            }
            scrollSeeded = true
        }
        scrolling = enabled
        grid = null
        pageStamp++
        save()
    }

    var screen: Screen by mutableStateOf(Screen.MAIN)
        private set

    var pageStamp by mutableIntStateOf(0)
        private set

    private val cells get() = cellsOf.getValue(screen)
    private val pages get() = pagesOf.getValue(screen)

    fun has(screen: Screen) = cellsOf.getValue(screen).isNotEmpty() || pagesOf.getValue(screen).isNotEmpty()

    fun show(screen: Screen) {
        if (screen == this.screen) return
        this.screen = screen
        pageStamp++
    }

    fun reset(screen: Screen) {
        cellsOf.getValue(screen).clear()
        pagesOf.getValue(screen).clear()
        pageStamp++
        save()
    }

    private val columnsBy = Screen.entries.filter { it.ownColumns }.associateWith { mutableIntStateOf(CLASSIC_COLUMNS) }
    private var mainColumns by mutableIntStateOf(CLASSIC_COLUMNS)

    fun columnsOf(screen: Screen) = columnsBy[screen]?.intValue ?: mainColumns

    val columns get() = columnsOf(screen)

    init {
        (Versioned.read(prefs.getString(LAYOUT, null), VERSION) { from, data ->
            if (from < 3 && data is JSONObject) {
                // Older launchers displayed every app as 1x1, even after trading cells with a widget.
                for (section in data.keys().asSequence().filter { it.startsWith("cells") }) {
                    val cells = data.optJSONObject(section) ?: continue
                    for (key in cells.keys()) if (listOf("app:", "shortcut:", "owl:", "folder:").any(key::startsWith)) {
                        cells.optJSONObject(key)?.put("w", 1)?.put("h", 1)
                    }
                }
            }
            data
        } as? JSONObject)?.let { data ->
            mainColumns = savedColumns(data, Screen.MAIN)
            for ((screen, c) in columnsBy) c.intValue = savedColumns(data, screen)
            load(data)
        }
    }

    private fun suffix(screen: Screen) = if (screen == Screen.MAIN) "" else "_${screen.key}"

    /** One saved before [screen] had its own columns has the main grid's. */
    private fun savedColumns(
        data: JSONObject,
        screen: Screen,
    ): Int {
        val main = data.optInt("columns", CLASSIC_COLUMNS).takeIf { it > 0 } ?: CLASSIC_COLUMNS
        return if (screen.ownColumns) data.optInt("columns${suffix(screen)}", main).takeIf { it > 0 } ?: main else main
    }

    private fun load(data: JSONObject) {
        // The main screen's keys are "cells" and "pages", as saved before there were two screens.
        scrollSeeded = data.optBoolean("scrollSeeded")
        for (mode in listOf(false, true)) for (screen in Screen.entries) {
            val suffix = suffix(screen) + if (mode) "_scroll" else ""
            data.optJSONObject("cells$suffix")?.mapEntries { _, c -> Cell(c.getInt("x"), c.getInt("y"), c.getInt("w"), c.getInt("h")) }?.let(cellLayouts.getValue(mode).getValue(screen)::putAll)
            data.optJSONObject("pages$suffix")?.let { p -> for (k in p.keys()) pageLayouts.getValue(mode).getValue(screen)[k] = p.optInt(k, 1) }
        }
    }

    fun seed(
        screen: Screen,
        seed: Map<String, Pair<Int, Cell?>>,
    ) {
        val cells = cellsOf.getValue(screen)
        val pages = pagesOf.getValue(screen)
        for ((key, at) in seed) {
            pages[key] = at.first
            at.second?.let { cells[key] = it }
        }
        pageStamp++
        save()
    }

    fun regrid(
        to: Int,
        tiles: List<List<HomeItem>>,
        screen: Screen = Screen.MAIN,
    ) {
        val from = columnsOf(screen)
        if (to == from) return
        val minWidth = tiles.flatten().associate { it.key to it.minSize.first }
        val fixed = tiles.flatten().filter { it is Shortcut || it is Folder }.mapTo(HashSet()) { it.key }
        val on = Screen.entries.filter { if (screen.ownColumns) it == screen else !it.ownColumns }
        for (mode in listOf(false, true)) for (s in on) {
            val screenCells = cellLayouts.getValue(mode).getValue(s)
            for ((key, c) in screenCells.toMap()) {
                val app = listOf("app:", "shortcut:", "owl:").any(key::startsWith)
                screenCells[key] = c.rescaled(from, to, minWidth[key] ?: 1, resize = key !in fixed && !app)
            }
        }
        columnsBy[screen]?.let { it.intValue = to } ?: run { mainColumns = to }
        val cells = cellsOf.getValue(screen)
        for (items in tiles) {
            val kept = ArrayList<Cell>()
            for (item in items) {
                val c = cells[item.key]?.let { if (item.resizable) it else it.copy(w = 1, h = 1) } ?: continue
                // Apps retain their requested size until place() can find them another spot.
                if (kept.any { it.overlaps(c) } && item !is Shortcut) cells.remove(item.key) else kept += c
            }
        }
        save()
    }

    fun page(
        name: String,
        screen: Screen = this.screen,
    ): Int? = pagesOf.getValue(screen)[name]

    fun chosenPage(
        name: String,
        screen: Screen = this.screen,
    ): Int? = pagesOf.getValue(screen)[name] ?: if (screen == Screen.MAIN) null else pagesOf.getValue(Screen.MAIN)[name]?.let(screen::fromMain)

    fun pageOn(
        name: String,
        filePage: Int,
        screen: Screen = this.screen,
    ): Int = chosenPage(name, screen) ?: screen.fromMain(filePage)

    fun setPage(
        name: String,
        page: Int,
        screen: Screen = this.screen,
    ) {
        pagesOf.getValue(screen)[name] = page
        pageStamp++
        save()
    }

    fun cell(
        name: String,
        screen: Screen = this.screen,
    ) = cellsOf.getValue(screen)[name]

    fun set(
        name: String,
        cell: Cell,
        screen: Screen = this.screen,
    ) {
        val cells = cellsOf.getValue(screen)
        if (cells[name] != cell) cells[name] = cell
    }

    fun portraitRows(size: String) = prefs.getInt(PORTRAIT_ROWS + (if (scrolling) "scroll_" else "") + size, 0).takeIf { it > 0 }

    fun setPortraitRows(
        size: String,
        rows: Int,
    ) {
        if (portraitRows(size) != rows) prefs.edit { putInt(PORTRAIT_ROWS + (if (scrolling) "scroll_" else "") + size, rows) }
    }

    var grid: Pair<Int, Int>? = null
        private set

    fun owner(items: List<HomeItem>): HomeItem? {
        val face = items.filter { it.isFace }.sortedBy { !pages.containsKey(it.key) }.firstOrNull() ?: return null
        return face.takeIf { items.none { !it.isFace && cells[it.key] != null } }
    }

    /** Never rewrites saved cells: a page made small for a while (keyboard, rotation) must not destroy the user's layout. */
    fun place(
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
    ): List<HomeItem> {
        grid = cols to rows
        val owner = owner(items)
        if (owner != null) return items.filter { it.key != owner.key }
        var changed = false
        val homeless = ArrayList<HomeItem>()
        // Regridding can make cells in an inactive mode overlap; resolve them when that page next shows.
        val kept = ArrayList<Cell>()
        for (item in items) cells[item.key]?.let { c ->
            if (kept.any { it.overlaps(c) }) {
                cells.remove(item.key)
                changed = true
            } else kept += c
        }
        for (item in items) {
            if (item.isFace) {
                homeless += item
                continue
            }
            if (cells[item.key] != null) continue
            val spot = freeSpot(item, items, cols, rows)
            if (spot == null) {
                homeless += item
                continue
            }
            cells[item.key] = spot
            changed = true
        }
        if (changed) save()
        return homeless
    }

    fun claim(
        item: HomeItem,
        others: List<HomeItem>,
    ): Boolean {
        val (cols, rows) = grid ?: return false
        val rest = others.filter { it.key != item.key }
        if (item.isFace) return rest.isEmpty()
        if (rest.any { it.isFace }) return false
        place(rest, cols, rows)
        cells[item.key] = freeSpot(item, others, cols, rows) ?: return false
        save()
        return true
    }

    /** Resizes [item] anchored at its top-left cell, pushing overlapping tiles downward; leaves the layout untouched if it cannot fit. */
    fun resizeApp(item: Shortcut, size: Pair<Int, Int>, others: List<HomeItem>): Boolean {
        if (size !in Shortcut.SIZES || item.folder != null || others.any { it.isFace }) return false
        val (cols, rows) = grid ?: return false
        val current = cells[item.key] ?: return false
        val next = current.copy(w = size.first, h = size.second)
        val pageCells = others.mapNotNull { o -> cells[o.key]?.let { o.key to it } }.toMap()
        val pushed = pushDownCells(pageCells, item.key, next, cols, if (scrolling) Int.MAX_VALUE else rows) ?: return false
        for ((key, cell) in pushed) set(key, cell)
        save()
        return true
    }

    /** Tries the other presets in order, so a blocked enlargement never prevents shrinking. */
    fun cycleAppSize(item: Shortcut, others: List<HomeItem>): Boolean {
        val current = cells[item.key]?.let { it.w to it.h } ?: return false
        val sizes = Shortcut.SIZES
        val start = sizes.indexOf(current)
        for (step in 1..sizes.size) {
            val next = sizes[(start + step) % sizes.size]
            if (next != current && resizeApp(item, next, others)) return true
        }
        return false
    }

    private fun freeSpot(
        item: HomeItem,
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
    ): Cell? {
        // Folders stay one cell; app and widget cells reserve their full size.
        val others = items.mapNotNull { other -> if (other.key == item.key) null else cells[other.key]?.let { if (other.resizable) it else it.copy(w = 1, h = 1) } }
        val (pw, ph) = item.size ?: (cols / 2 to 3)
        val w = pw.coerceIn(1, cols)
        val h = if (scrolling) ph.coerceAtLeast(1) else ph.coerceIn(1, rows)
        val bottom = if (scrolling) maxOf(rows, (others.maxOfOrNull { it.bottom } ?: 0) + h) else rows
        for (y in 0..bottom - h) for (x in 0..cols - w) {
            val c = Cell(x, y, w, h)
            if (others.none { it.overlaps(c) }) return c
        }
        return null
    }

    fun clearCell(
        name: String,
        screen: Screen = this.screen,
    ) {
        cellsOf.getValue(screen).remove(name)
    }

    fun remove(name: String) {
        for (mode in listOf(false, true)) {
            for (c in cellLayouts.getValue(mode).values) c.remove(name)
            for (p in pageLayouts.getValue(mode).values) p.remove(name)
        }
        pageStamp++
        save()
    }

    /** A folder replaces its first app, or its last remaining app replaces it, in both layouts. */
    fun inherit(from: String, to: String, size: Pair<Int, Int>? = null) {
        for (mode in listOf(false, true)) for (s in Screen.entries) {
            val cells = cellLayouts.getValue(mode).getValue(s)
            val pages = pageLayouts.getValue(mode).getValue(s)
            cells[from]?.let { cells.putIfAbsent(to, if (size == null) it else it.copy(w = size.first, h = size.second)) }
            pages[from]?.let { pages.putIfAbsent(to, it) }
        }
        pageStamp++
    }

    @Volatile var geometry: Triple<Float, Float, Int>? = null

    @Volatile var pageSize: Pair<Int, Int>? = null

    @Volatile var turned = false

    fun tilePx(
        cells: Pair<Int, Int>,
        metrics: android.util.DisplayMetrics,
    ): Pair<Int, Int> {
        val (cellW, cellH, gap) =
            geometry ?: run {
                val gap = Math.round(6 * metrics.density)
                val cell = (metrics.widthPixels - gap) / columns.toFloat()
                Triple(cell, cell, gap)
            }
        val (across, down) = if (turned) cells.second to cells.first else cells
        return (across * cellW).toInt() - gap to (down * cellH).toInt() - gap
    }

    fun pagePx(metrics: android.util.DisplayMetrics) = pageSize ?: (metrics.widthPixels to (metrics.heightPixels * 0.8f).toInt())

    fun save() {
        val data = JSONObject().put("columns", mainColumns).put("scrollSeeded", scrollSeeded)
        for ((screen, c) in columnsBy) data.put("columns${suffix(screen)}", c.intValue)
        for (mode in listOf(false, true)) for (screen in Screen.entries) {
            val suffix = suffix(screen) + if (mode) "_scroll" else ""
            val json = JSONObject()
            for ((name, c) in cellLayouts.getValue(mode).getValue(screen)) json.put(name, JSONObject().put("x", c.x).put("y", c.y).put("w", c.w).put("h", c.h))
            data.put("cells$suffix", json).put("pages$suffix", JSONObject(pageLayouts.getValue(mode).getValue(screen) as Map<*, *>))
        }
        prefs.edit { putString(LAYOUT, Versioned.write(VERSION, data)) }
        onSave()
    }

    var onSave: () -> Unit = {}

    private companion object {
        const val LAYOUT = "layout"
        const val VERSION = 3
        const val PORTRAIT_ROWS = "portrait_rows_"
    }
}
