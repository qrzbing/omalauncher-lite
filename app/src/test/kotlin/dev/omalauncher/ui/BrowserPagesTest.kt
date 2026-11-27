package dev.omalauncher.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserPagesTest {
    @Test fun replacingHomeKeepsTimersActiveUntilTheLastHomeStopsAndResumesOnReturn() {
        try {
            assertFalse(BrowserPages.started)
            BrowserPages.started(true)
            assertTrue(BrowserPages.started)
            // Home-role selection starts a replacement before the previous activity stops.
            BrowserPages.started(true)
            BrowserPages.started(false)
            assertTrue(BrowserPages.started)
            BrowserPages.started(false)
            assertFalse(BrowserPages.started)
            // Returning from another app or waking the screen resumes the remaining pages.
            BrowserPages.started(true)
            assertTrue(BrowserPages.started)
            BrowserPages.started(false)
            assertFalse(BrowserPages.started)
        } finally {
            repeat(3) { BrowserPages.started(false) }
        }
    }
}
