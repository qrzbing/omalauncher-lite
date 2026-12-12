package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    @Test fun shadeTargetResolvesSingleAndSplitModes() {
        assertNull(resolveShadeTarget(Gestures.NONE, 100f, 1080f))
        assertNull(resolveShadeTarget("custom.owl", 100f, 1080f))
        assertEquals(ShadeTarget.Notifications, resolveShadeTarget(Gestures.NOTIFICATIONS, 900f, 1080f))
        assertEquals(ShadeTarget.QuickSettings, resolveShadeTarget(Gestures.QUICK_SETTINGS, 100f, 1080f))

        assertEquals(ShadeTarget.Notifications, resolveShadeTarget(Gestures.NOTIFICATIONS_SPLIT, 0f, 1080f))
        assertEquals(ShadeTarget.Notifications, resolveShadeTarget(Gestures.NOTIFICATIONS_SPLIT, 539f, 1080f))
        assertEquals(ShadeTarget.QuickSettings, resolveShadeTarget(Gestures.NOTIFICATIONS_SPLIT, 540f, 1080f))
        assertEquals(ShadeTarget.QuickSettings, resolveShadeTarget(Gestures.NOTIFICATIONS_SPLIT, 1079f, 1080f))
        assertEquals(ShadeTarget.Notifications, resolveShadeTarget(Gestures.NOTIFICATIONS_SPLIT, 200f, 0f))

        assertTrue(Gestures.isShade(Gestures.NOTIFICATIONS))
        assertTrue(Gestures.isShade(Gestures.QUICK_SETTINGS))
        assertTrue(Gestures.isShade(Gestures.NOTIFICATIONS_SPLIT))
        assertFalse(Gestures.isShade(Gestures.NONE))
        assertFalse(Gestures.isShade(Gestures.LOCK))
    }

    @Test fun topOverscrollTriggersOnceAfterThresholdOnlyFromRestAtTop() {
        val tracker = TopOverscrollTracker(thresholdPx = 100f)
        tracker.onDown(200f)
        assertEquals(200f, tracker.startX)

        assertEquals(OverscrollStep.Consume, tracker.step(0f, 0f, 0f, 40f, userInput = true))
        assertEquals(OverscrollStep.Consume, tracker.step(0f, 0f, 0f, 40f, userInput = true))
        assertEquals(OverscrollStep.Trigger, tracker.step(0f, 0f, 0f, 25f, userInput = true))
        // Further pull in the same gesture is consumed without firing twice.
        assertEquals(OverscrollStep.Consume, tracker.step(0f, 0f, 0f, 80f, userInput = true))

        // Next finger down resets state cleanly.
        tracker.onDown(800f)
        assertEquals(800f, tracker.startX)
        assertEquals(OverscrollStep.Trigger, tracker.step(0f, 0f, 0f, 120f, userInput = true))
    }

    @Test fun priorVerticalOrHorizontalScrollBlocksShadeTrigger() {
        val tracker = TopOverscrollTracker(thresholdPx = 100f)

        // User scrolls back to the top from further down: overscroll after reaching top must NOT trigger.
        tracker.onDown(300f)
        assertEquals(OverscrollStep.Ignore, tracker.step(0f, 30f, 0f, 0f, userInput = true))
        assertEquals(OverscrollStep.Ignore, tracker.step(0f, 0f, 0f, 150f, userInput = true))

        // Horizontal paging in the same gesture must NOT trigger.
        tracker.onDown(300f)
        assertEquals(OverscrollStep.Ignore, tracker.step(12f, 0f, 0f, 0f, userInput = true))
        assertEquals(OverscrollStep.Ignore, tracker.step(0f, 0f, 0f, 150f, userInput = true))

        // Diagonal drag dominated by X must NOT trigger.
        tracker.onDown(300f)
        assertEquals(OverscrollStep.Ignore, tracker.step(0f, 0f, 80f, 40f, userInput = true))

        // Non-user fling momentum must NOT trigger.
        tracker.onDown(300f)
        assertEquals(OverscrollStep.Ignore, tracker.step(0f, 0f, 0f, 200f, userInput = false))
    }
}
