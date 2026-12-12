package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntRect
import dev.omalauncher.widgets.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTileMoveTest {
    private val app = Cell(0, 0, 2, 2)
    private val widget = Cell(3, 0, 3, 3)

    @Test fun tradingPlacesKeepsBothSizes() {
        assertEquals(Cell(3, 0, 2, 2) to Cell(0, 0, 3, 3), swapAppCells(app, widget, 6, 6, emptyList(), emptyList(), true))
    }

    @Test fun aSwapNeedsRoomAtBothDestinations() {
        assertNull(swapAppCells(app, widget, 6, 6, listOf(Cell(2, 2, 1, 1)), emptyList(), false))
        assertNull(swapAppCells(app, widget, 6, 6, emptyList(), listOf(Cell(4, 1, 1, 1)), false))
        assertNull(swapAppCells(app, Cell(5, 0, 1, 1), 6, 6, emptyList(), emptyList(), false))
    }

    @Test fun adjacentTilesMustNotOverlapAfterSwapping() {
        assertNull(swapAppCells(app, Cell(2, 0, 4, 2), 6, 6, emptyList(), emptyList(), true))
        assertEquals(Cell(2, 0, 2, 2) to Cell(0, 0, 4, 2), swapAppCells(app, Cell(2, 0, 4, 2), 6, 6, emptyList(), emptyList(), false))
    }

    @Test fun theCornerButtonLeavesSmallTilesDraggableAndStaysInsideTheirEdges() {
        val tile = IntRect(10, 20, 110, 120)
        val button = appSizeButtonRect(tile, 132)
        assertEquals(IntRect(61, 71, 110, 120), button)
        assertTrue(button.has(Offset(95f, 105f)))
        assertFalse(button.has(Offset(30f, 40f)))
        assertFalse(button.has(Offset(60f, 70f)))
        assertFalse(button.has(Offset(115f, 105f)))
        assertEquals(IntRect(366, 166, 410, 210), appSizeButtonRect(IntRect(10, 10, 410, 210), 44))
    }

    @Test fun centerZoneSeparatesFolderGroupingFromPushDownEdges() {
        val tile = IntRect(100, 100, 200, 200)
        assertTrue(tile.inCenterZone(Offset(150f, 150f)))
        assertTrue(tile.inCenterZone(Offset(130f, 170f)))
        assertFalse(tile.inCenterZone(Offset(105f, 150f)))
        assertFalse(tile.inCenterZone(Offset(195f, 150f)))
        assertFalse(tile.inCenterZone(Offset(150f, 105f)))
        assertFalse(tile.inCenterZone(Offset(150f, 195f)))
    }
}
