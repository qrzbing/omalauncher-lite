package dev.omalauncher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeReturnDebounceTest {
    @Test
    fun ignoresHomeIntentWhileAway() {
        assertFalse(shouldTriggerHomeAgain(away = true, nowMs = 10_000L, returnedAtMs = Long.MIN_VALUE))
        assertFalse(shouldTriggerHomeAgain(away = true, nowMs = 10_000L, returnedAtMs = 1_000L))
    }

    @Test
    fun ignoresDuplicateHomeIntentRightAfterReturningFromApp() {
        assertFalse(shouldTriggerHomeAgain(away = false, nowMs = 1_062L, returnedAtMs = 1_000L))
        assertFalse(shouldTriggerHomeAgain(away = false, nowMs = 1_349L, returnedAtMs = 1_000L))
    }

    @Test
    fun allowsHomeAgainAfterDebounceOrInitialLaunch() {
        assertTrue(shouldTriggerHomeAgain(away = false, nowMs = 1_350L, returnedAtMs = 1_000L))
        assertTrue(shouldTriggerHomeAgain(away = false, nowMs = 500L, returnedAtMs = Long.MIN_VALUE))
    }
}
