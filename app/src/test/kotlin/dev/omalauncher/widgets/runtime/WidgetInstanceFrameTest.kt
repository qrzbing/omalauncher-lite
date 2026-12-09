package dev.omalauncher.widgets.runtime

import dev.omalauncher.ui.EmbeddedBrowser
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.WidgetError
import kotlinx.coroutines.flow.Flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class WidgetInstanceFrameTest {
    private class Nothing : Services {
        override fun browser(
            url: String?,
            js: Boolean,
            zoom: Double,
        ): EmbeddedBrowser = error("no browser")


        override suspend fun http(
            url: String,
            headers: Map<String, String>,
            timeoutSeconds: Int,
            body: ByteArray?,
            method: String,
            pin: String?,
        ): HttpResult = error("no http")



        override fun android(name: String): Value = error("no android")

        override fun act(
            name: String,
            args: List<Value>,
            done: () -> Unit,
        ) = error("no act")




    }

    private fun widget(
        src: String,
        errors: MutableList<String>,
    ) = WidgetInstance(Compiler.compile(src), Nothing(), { errors += it })

    @Test fun dataDrivenLegacyAppReferencesFailBeforeReachingNativeServices() {
        val errors = ArrayList<String>()
        val w = widget("widget { meta { owl: 28 }\n state menu = null\n Text { text: 1 } }", errors)
        for (key in listOf("l:foot", "linux:foot")) {
            assertTrue(assertThrows(WidgetError::class.java) { w.act("open", listOf(Str(key))) }.message!!.contains("Linux app reference"))
            assertThrows(WidgetError::class.java) { w.act("appAction", listOf(Str("pin"), Str(key))) }
            assertThrows(WidgetError::class.java) { w.shortcutsInto(key, 0) }
            assertNull(w.image("icon:$key"))
        }
        assertTrue(assertThrows(WidgetError::class.java) { w.act("appAction", listOf(Str("voice"), Str("o:app.owl"))) }.message!!.contains("appAction(voice)"))
        assertTrue(errors.any { it.contains("Linux app reference") })
    }

    @Test fun everyFrameMovesByTheTimeSinceTheLastFrame() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state x = 0\n every frame { x = x + 100 * dt }\n Text { text: x } }", errors)
        assertTrue(w.runsEachFrame)
        repeat(60) { w.frame(1.0 / 60) }
        assertEquals(100.0, (w.read(0) as Num).v, 1e-9)
        w.frame(60.0)
        assertEquals(110.0, (w.read(0) as Num).v, 1e-9)
        assertTrue(errors.isEmpty())
    }

    @Test fun manyFramesASecondAreNotHeldBack() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state n = 0\n every frame { n = n + 1 }\n Text { text: n } }", errors)
        repeat(120) { w.frame(1.0 / 120) }
        assertEquals(120.0, (w.read(0) as Num).v, 0.0)
        assertTrue(errors.isEmpty())
    }

    @Test fun aWidgetWithoutItRunsNothing() {
        val w = widget("widget {\n meta { owl: 21 }\n state n = 0\n every 1s { n = n + 1 }\n Text { text: n } }", ArrayList())
        assertTrue(!w.runsEachFrame)
        w.frame(0.016)
        assertEquals(0.0, (w.read(0) as Num).v, 0.0)
    }

    @Test fun aTapBetweenSlowFramesReadsTheClockNotTheLastFrame() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state startT = 0\n onTap: { startT = time }\n Text { text: startT } }", errors)
        w.startClock(System.nanoTime() - 5_000_000_000L)
        w.time = 1.0
        w.program.onTap!!.run(w.root, emptyList())
        val tapped = (w.read(0) as Num).v
        assertTrue("tap read $tapped", tapped >= 5.0)
        w.time = 4.0
        assertTrue(w.time() >= tapped)
        assertTrue(errors.isEmpty())
    }

    @Test fun everyFrameReadsTheFramesTime() {
        val errors = ArrayList<String>()
        val w = widget("widget {\n meta { owl: 21 }\n state t = 0\n every frame { t = time }\n Text { text: t } }", errors)
        w.startClock(System.nanoTime() - 5_000_000_000L)
        w.time = 1.0
        w.frame(1.0 / 60)
        assertEquals(1.0, (w.read(0) as Num).v, 0.0)
        assertTrue(errors.isEmpty())
    }
}
