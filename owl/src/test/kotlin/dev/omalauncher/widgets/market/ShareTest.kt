package dev.omalauncher.widgets.market

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Lexer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.zip.Deflater

class ShareTest {
    private val widget =
        """
        widget "Disk Free" {
          meta { description: "Free space on the root disk"; version: "1.0"; license: "MIT" }
          size: 3x2
          source df = http('https://example.com/data') every 60s
          Text { text: df ?? "…" }
        }
        """.trimIndent()

    @Test fun aWidgetSurvivesTheRoundTrip() {
        val link = Share.link(widget)
        assertTrue(link.startsWith("https://simonschubert.github.io/omarchy-widgets/w#owl1."))
        assertTrue(Share.fits(link))
        assertEquals(widget, Share.decode(link))
        assertEquals(widget, Share.decode(link.substringAfter('#')))
        assertEquals(widget, Share.decode("  " + link + "\n"))
    }

    @Test fun itReadsWhatTheDesktopWrites() {
        // `omarchy-widgets share` on a file holding "widget \"hi\" {\n  Text { text: \"hi\" }\n}\n", made with Perl's zlib.
        assertEquals("widget \"hi\" {\n  Text { text: \"hi\" }\n}\n", Share.decode(DESKTOP))
    }

    @Test fun textBeyondAsciiSurvives() {
        val s = "widget \"x\" { Text { text: \"…° ✓ 日本\" } }"
        assertEquals(s, Share.decode(Share.encode(s)))
    }

    @Test fun anythingElseIsRefused() {
        assertThrows(ShareError::class.java) { Share.decode("https://example.com/") }
        assertThrows(ShareError::class.java) { Share.decode("owl1.!!!") }
        assertThrows(ShareError::class.java) { Share.decode("owl1.AAAA") }
        val link = Share.link(widget)
        assertThrows(ShareError::class.java) { Share.decode(link.dropLast(12)) }
    }

    @Test fun aSmallLinkThatUnpacksHugeIsRefused() {
        val d = Deflater(9, true)
        d.setInput(ByteArray(10 * 1024 * 1024) { 'a'.code.toByte() })
        d.finish()
        val buf = ByteArray(64 * 1024)
        val n = d.deflate(buf)
        d.end()
        val bomb = "owl1." + Base64.getUrlEncoder().withoutPadding().encodeToString(buf.copyOf(n))
        assertTrue(bomb.length < 20_000)
        val e = assertThrows(ShareError::class.java) { Share.decode(bomb) }
        assertTrue(e.message!!.contains("KB"))
    }

    @Test fun aSharedWidgetSaysWhatItRunsAndWhatLooksRisky() {
        val s = Shared(widget)
        assertNull(s.error)
        assertEquals("Disk Free", s.name)
        assertEquals("shared-disk-free.owl", s.fileName)
        assertEquals(listOf("http GET https://example.com/data"), s.commands)
        assertTrue(s.risks.isEmpty())


    }

    @Test fun aWidgetThatDoesNotCompileSaysWhy() {
        val s = Shared("widget { Nope {} }")
        assertTrue(s.error!!.startsWith("doesn't compile"))
        assertFalse(s.fileName.isEmpty())
    }

    @Test fun mostStoreWidgetsFitOneCode() {
        // A widget the size of the store's median, 1.8 KB, leaves plenty of room.
        assertTrue(Share.fits(Share.link(widget.repeat(4))))
    }

    @Test fun whereItSitsOnTheHomeScreenStaysHome() {
        val placed =
            """
            widget "t" {
              meta { description: "x" }
              page: 2
              order: 3   // after the clock
              size: 3x2; page: 4
              let page = 1
              let o = page > 0 ? page : 2
              Text { text: "page: ${'$'}{o}" }
            }
            """.trimIndent()
        assertEquals(
            """
            widget "t" {
              meta { description: "x" }
              size: 3x2;
              let page = 1
              let o = page > 0 ? page : 2
              Text { text: "page: ${'$'}{o}" }
            }
            """.trimIndent(),
            Share.prepare(placed),
        )
        val p = Compiler.compile(Share.prepare(placed))
        assertEquals(1, p.page)
        assertEquals(0, p.order)
    }

    @Test fun minifiedItLosesCommentsAndSpacesAndComesBackLaidOut() {
        val text =
            """
            // A header.
            widget "t" {
              // Above.
              source s = cmd('echo // not a comment') every 5s   // after
              let n = -1 + (2 - -3) * f(4)[0]
              let ok = !true ? n : 2.5

              /* a block
                 over lines */
              Column {
                for v, k in [1, 2] { Text { text: "a // ${'$'}{v + k}" } }  /* inline */ Text { text: s }
              }
            }
            """.trimIndent()
        val small = Share.minify(text)
        assertEquals(
            "widget\"t\"{\n" +
                "source s=cmd('echo // not a comment')every 5s\n" +
                "let n=-1+(2--3)*f(4)[0]\n" +
                "let ok=!true?n:2.5\n" +
                "Column{\n" +
                "for v,k in[1,2]{Text{text:\"a // ${'$'}{v + k}\"}}Text{text:s}\n" +
                "}\n" +
                "}\n",
            small,
        )
        assertEquals(
            """
            widget "t" {
              source s = cmd('echo // not a comment') every 5s
              let n = -1 + (2 - -3) * f(4)[0]
              let ok = !true ? n : 2.5
              Column {
                for v, k in [1, 2] { Text { text: "a // ${'$'}{v + k}" } } Text { text: s }
              }
            }

            """.trimIndent(),
            Share.format(small),
        )
        // Scanned, it arrives laid out; a link with the comments arrives as written.
        assertEquals(Share.format(small), Share.decode(Share.encode(small)))
        assertEquals(text, Share.decode(Share.encode(text)))
    }

    @Test fun minifiedBundledWidgetsStillCompileTheSame() {
        val files = java.io.File("../app/src/main/assets/widgets").walk().filter { it.extension == "owl" }.toList()
        assertTrue(files.size > 5)
        fun tokens(s: String) = Lexer(s).run().map { Triple(it.type, it.text, it.nl) }
        for (f in files) {
            val text = Share.prepare(f.readText())
            val small = Share.minify(text)
            val back = Share.format(small)
            // The same tokens, broken over the same lines: the same program.
            assertEquals(f.name, tokens(text), tokens(small))
            assertEquals(f.name, tokens(text), tokens(back))
            val p = Compiler.compile(back)
            assertEquals(f.name, if (p.isFace) 0 else 1, p.page)
            assertEquals(f.name, 0, p.order)
            assertTrue(f.name, small.length < text.length)
            assertEquals(f.name, back, Share.format(back))
        }
    }

    @Test fun aPasteLinkCarriesOnlyTheId() {
        val link = Share.pasteLink("4HD3FB7KD")
        assertEquals("https://simonschubert.github.io/omarchy-widgets/w#dpaste.4HD3FB7KD", link)
        assertEquals("4HD3FB7KD", Share.pasteId(link))
        assertEquals("4HD3FB7KD", Share.pasteId("dpaste.4HD3FB7KD\n"))
        assertNull(Share.pasteId(Share.link(widget)))
        assertNull(Share.pasteId("dpaste.../x"))
        assertNull(Share.pasteId("https://example.com/"))
        assertTrue(Share.fits(link))
    }

    companion object {
        const val DESKTOP = "owl1.K89MSU8tUVDKyFRSqOZSUAhJrShRqFYoAVJWENFarlouAA"
    }
}
