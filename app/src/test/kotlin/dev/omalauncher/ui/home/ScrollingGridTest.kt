package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Cell
import org.junit.Assert.*
import org.junit.Test

class ScrollingGridTest {
    private fun grid(width: Int = 600, height: Int = 900, rows: Int = 0, scrolling: Boolean = true) = Grid(width, height, 6, GridPad(0, 0, 0, 0), 6, used = rows, scrolling = scrolling)

    @Test fun extendingThePageKeepsExistingTilesAtTheirOriginalSize() {
        val one = grid()
        val long = grid(rows = 60)
        assertEquals(one.rect(Cell(0, 0, 2, 3)), long.rect(Cell(0, 0, 2, 3)))
        assertTrue(long.contentHeight > one.height)
        assertTrue(long.rect(Cell(0, 59, 1, 1)).bottom <= long.contentHeight)
        assertEquals(900, grid(rows = 60, scrolling = false).contentHeight)
    }

    @Test fun landscapeStillExtendsVerticallyAndFindsTheSameCells() {
        val landscape = grid(width = 900, height = 450, rows = 30)
        val a = landscape.rect(Cell(1, 1, 1, 1))
        val b = landscape.rect(Cell(1, 20, 1, 1))
        assertEquals(a.left, b.left)
        assertTrue(b.top > a.bottom)
        assertEquals(20, landscape.rowLine(androidx.compose.ui.geometry.Offset(b.left.toFloat(), b.top.toFloat())))
        assertTrue(landscape.contentHeight > landscape.height)
    }

    @Test fun homeBottomPadMatchesVisibleBottomBars() {
        assertEquals(12, homeBottomPad(hasSide = true, barRoomPx = 150, stripPx = 140, gapPx = 15, outerPx = 12))
        assertEquals(305, homeBottomPad(hasSide = false, barRoomPx = 150, stripPx = 140, gapPx = 15, outerPx = 12))
        assertEquals(150, homeBottomPad(hasSide = false, barRoomPx = 150, stripPx = 0, gapPx = 15, outerPx = 12))
        assertEquals(167, homeBottomPad(hasSide = false, barRoomPx = 0, stripPx = 140, gapPx = 15, outerPx = 12))
        assertEquals(12, homeBottomPad(hasSide = false, barRoomPx = 0, stripPx = 0, gapPx = 15, outerPx = 12))
    }

    @Test fun sideRailWidthMatchesVisibleLandscapeBars() {
        assertEquals(287, sideRailWidthPx(showPromptBar = true, showRecentApps = true, stripPx = 140, barPx = 120, gapPx = 15, outerPx = 12))
        assertEquals(132, sideRailWidthPx(showPromptBar = true, showRecentApps = false, stripPx = 140, barPx = 120, gapPx = 15, outerPx = 12))
        assertEquals(152, sideRailWidthPx(showPromptBar = false, showRecentApps = true, stripPx = 140, barPx = 120, gapPx = 15, outerPx = 12))
        assertEquals(0, sideRailWidthPx(showPromptBar = false, showRecentApps = false, stripPx = 140, barPx = 120, gapPx = 15, outerPx = 12))
    }
}
