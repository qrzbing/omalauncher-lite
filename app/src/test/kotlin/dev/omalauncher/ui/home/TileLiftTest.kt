package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import dev.omalauncher.ui.home.HomeInput.Companion.liftAndCut
import dev.omalauncher.ui.home.HomeInput.Companion.typingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class TileLiftTest {
    private val tall = Rect(0f, 100f, 1000f, 2000f)

    private fun lift(
        bounds: Rect,
        ime: Int,
        target: Int = ime,
        margin: Float = 8f,
    ) = liftAndCut(bounds, ime, target, windowHeight = 2400, margin = margin, top = 50f, minHeight = 64f)

    @Test fun aFieldKeepsItsTallTileAboveTheKeyboard() {
        val bounds = typingBounds(fieldFocused = true, tile = tall, surface = null)!!
        val (l, c) = lift(bounds, 900)
        assertEquals(50f, l, 0f)
        assertEquals(458f, c, 0f)
        assertEquals(1492f, bounds.bottom - l - c, 0f)
    }

    @Test fun aFieldWaitsForItsOwnTileRatherThanABrowsersBounds() {
        assertNull(typingBounds(fieldFocused = true, tile = null, surface = tall))
        val next = Rect(0f, 1000f, 1000f, 1800f)
        assertEquals(308f to 0f, lift(typingBounds(fieldFocused = true, tile = next, surface = null)!!, 900))
    }

    @Test fun nothingTypingLiftsNothing() {
        assertNull(typingBounds(fieldFocused = false, tile = tall, surface = null))
    }

    @Test fun aClosedKeyboardLiftsNothingAndReopeningLiftsAgain() {
        assertEquals(0f to 0f, lift(tall, 0))
        assertEquals(50f to 458f, lift(tall, 900))
    }

    @Test fun theCutFollowsTheKeyboardsTargetNotItsAnimation() {
        assertEquals(0f to 458f, lift(tall, 0, target = 900))
        assertEquals(50f to 458f, lift(tall, 450, target = 900))
        assertEquals(50f to 458f, lift(tall, 900))
        assertEquals(50f to 158f, lift(tall, 600))
    }

    @Test fun aBrowserFallsBackToItsOwnBounds() {
        assertSame(tall, typingBounds(fieldFocused = false, tile = null, surface = tall))
    }

    @Test fun aBrowserRetainsAMinimumHeightWhileLifted() {
        val bounds = typingBounds(fieldFocused = false, tile = null, surface = tall)!!
        assertSame(tall, bounds)
        val (l, c) = lift(bounds, 900, margin = 108f)
        assertEquals(50f, l, 0f)
        assertEquals(558f, c, 0f)
        assertEquals(1392f, bounds.bottom - l - c, 0f)
        val (_, most) = lift(bounds, 2500, margin = 108f)
        assertEquals(1836f, most, 0f)
        assertEquals(64f, bounds.height - most, 0f)
    }
    @Test fun aPressOutsideTheLiftedFieldReleasesFocus() {
        val input = HomeInput()
        var released = false
        input.focused(TileField(Any()) { released = true })
        input.tile = tall
        val lift = input.liftFor(900, 900, 2400, 8f, 50f, 64f)
        input.pressAt(Offset(500f, 500f - lift))
        assertTrue(input.typing)
        assertFalse(released)
        input.pressAt(Offset(1100f, 500f - lift))
        assertFalse(input.typing)
        assertTrue(released)
    }

    @Test fun leavingAPageReleasesItsField() {
        val input = HomeInput()
        var released = false
        input.focused(TileField(Any()) { released = true })
        input.deactivate()
        assertFalse(input.typing)
        assertTrue(released)
        assertNull(input.tile)
    }
}
