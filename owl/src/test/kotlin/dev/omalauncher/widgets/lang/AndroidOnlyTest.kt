package dev.omalauncher.widgets.lang

import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.Review
import dev.omalauncher.widgets.market.Share
import dev.omalauncher.widgets.market.Shared
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidOnlyTest {
    private fun widget(body: String) = "widget \"native\" {\n meta { owl: 28; description: \"Android phone widget\"; version: \"1\"; license: \"MIT\" }\n $body\n}"

    @Test fun removedCapabilitiesAreRejectedByLocalSharedAndStoreCompilers() {
        val cases = listOf(
            "source x = cmd(\"date\")\nText { text: x }",
            "source x = cmd(\"date\") optional\nText { text: x }",
            "source x = stream(\"tail -f x\") optional\nText { text: x }",
            "source x = file(\"~/x\") optional\nText { text: x }",
            "requires { pacman: [\"curl\"] }\nText { text: 1 }",
            "requires { pacman: \"curl\" }\nText { text: 1 }",
            "requires { pacman: null }\nText { text: 1 }",
            "let packages = []\nrequires { pacman: packages }\nText { text: 1 }",
            "requires { pacman: []; pip: [\"requests\"] }\nText { text: 1 }",
            "Terminal { }",
            "Text { text: 1; onTap: terminal(\"top\") }",
            "Text { text: 1; onTap: app(\"foot\") }",
            "state out = null\nText { text: out; onTap: out = run(\"date\") }",
            "Text { text: 1; onTap: run(\"date\") }",
            "Text { text: 1; onTap: ask(\"hello\") }",
            "Text { text: 1; onTap: open(\"l:foot\") }",
            "Text { text: 1; onTap: open(\"linux:foot\") }",
            "state choice = true\nText { text: 1; onTap: open(choice ? \"a:org.pkg\" : \"l:foot\") }",
            "state id = \"foot\"\nText { text: 1; onTap: open(\"l:\${id}\") }",
            "state menu = null\nText { text: 1; onTap: menu = shortcuts(\"l:foot\") }",
            "state menu = null\nstate choice = true\nText { text: 1; onTap: menu = shortcuts(choice ? \"a:org.pkg\" : \"linux:foot\") }",
            "Text { text: 1; onTap: appAction(\"pin\", \"l:foot\") }",
            "state choice = true\nText { text: 1; onTap: appAction(choice ? \"edit\" : \"voice\", \"o:app.owl\") }",
            "Image { src: \"icon:l:foot\" }",
            "Image { src: \"mask:linux:foot\" }",
            "state id = \"foot\"\nImage { src: \"icon:linux:\${id}\" }",
            "state choice = true\nImage { src: choice ? \"icon:a:org.pkg\" : \"icon:l:foot\" }",
            "source x = android.agents\nText { text: x }",
            "source x = android.modifiers\nText { text: x }",
            "Text { text: 1; onTap: launcher(\"linux\") }",
            "Text { text: 1; onTap: launcher(\"agents\") }",
            "Text { text: 1; onTap: appAction(\"voice\", \"o:app.owl\") }",
            "Text { text: 1; onTap: pressKey(\"enter\") }",
            "Text { text: 1; onTap: typeText(\"hi\") }",
            "Text { text: 1; onTap: latch(\"ctrl\") }",
            "Text { text: 1; onTap: pickImages() }",
            "Text { text: 1; font: \"~/font.ttf\" }",
            "Text { text: 1; font: \"/system/fonts/font.ttf\" }",
            "Image { src: \"~/photo.png\" }",
            "Text { text: 1; onTap: sound(\"~/audio.ogg\") }",
            "component Old() { Text { text: 1; onTap: terminal(\"top\") } }\nText { text: 1 }",
            "if false { Text { text: 1; onTap: terminal(\"top\") } }",
        )
        for (body in cases) {
            val src = widget(body)
            val error = assertThrows(body, CompileError::class.java) { Compiler.compile(src) }
            assertTrue("$body: ${error.message}", error.message!!.contains("unsupported in Android-only OWL:"))
            val shared = Shared(Share.decode(Share.link(src)))
            assertNull(body, shared.program)
            assertTrue(body, shared.error!!.contains(error.message!!))
            val review = Review("widgets/test/native/widget.owl", src)
            assertNull(body, review.program)
            assertTrue(body, review.errors.single().contains(error.message!!))
        }
        assertThrows(CompileError::class.java) { Compiler.compile("keybar { Text { text: 1 } }") }
    }

    @Test fun nativeNetworkBrowserInputAndPageActionsRemainAvailable() {
        val src = widget("""
            source battery = android.battery
            source speech = android.speech
            source data = http("http://example.com/data", {Accept: "application/json"}) json status
            source feed = ws("ws://example.com/feed") json status
            state result = ""
            state page = 2
            Column {
                Text { text: battery.level; onTap: androidApp("org.pkg") }
                Input { text: result; onChange: result = value; onSubmit: post("http://example.com/save", {text: value}) }
                Button { text: "dictate"; onTap: speech("start") }
                Button { text: "open"; onTap: open("a:org.pkg") }
                Button { text: "page"; onTap: launcher("page:2") }
                Button { text: "face"; onTap: launcher("page:-1") }
                Button { text: "next"; onTap: launcher("page:${'$'}{int(page)}") }
                Button { text: "settings"; onTap: launcher(page > 1 ? "style" : "settings") }
                Browser { url: "https://example.com/"; js: true }
            }
        """.trimIndent())
        val p = Compiler.compile(src)
        assertTrue(p.browser)
        assertTrue(p.globals.filterIsInstance<Global.Source>().any { it.kind == "http" })
        assertNotNull(Shared(src).program)
        assertNotNull(Review("widgets/test/native/widget.owl", src).program)
    }

    @Test fun emptyPackageDeclarationsRemainCompatibleAcrossImportPaths() {
        for (declaration in listOf("requires {}", "requires { pacman: [] }", "requires { pacman: []; pip: [] }")) {
            val src = widget("$declaration\nsource apps = android.apps\nText { text: len(apps) }")
            val program = Compiler.compile(src)
            assertEquals(listOf("read installed Android apps (names, packages and icons)"), program.commands)
            assertNotNull(Shared(Share.decode(Share.link(src))).program)
            val entry = Review("widgets/test/native/widget.owl", src).entry(null)
            assertTrue(entry.requires.isEmpty())
            assertTrue(Catalog.parse(Catalog.write(listOf(entry), "now")).single().supported)
        }
    }

    @Test fun nativeAppReferenceKindsRemainSupported() {
        for (key in listOf("a:org.pkg", "s:shortcut", "o:app.owl", "x:3", "org.pkg")) {
            Compiler.compile(widget("state menu = null\nColumn { Text { text: 1; onTap: open(\"$key\") }; Text { text: 1; onTap: appAction(\"pin\", \"$key\") }; Text { text: 1; onTap: menu = shortcuts(\"$key\") }; Image { src: \"icon:$key\" } }"))
        }
    }

    @Test fun catalogMetadataIsOnlyAPreviewAndMissingCommandsCannotApproveContents() {
        val native = Review("widgets/test/native/widget.owl", widget("Text { text: 1 }")).entry(null)
        assertTrue(native.supported)
        assertTrue(native.copy(requires = mapOf("pacman" to emptyList())).supported)
        assertFalse(native.copy(requires = mapOf("pacman" to listOf("curl"))).supported)
        assertFalse(native.copy(commands = listOf("if Linux is installed: date")).supported)
        assertFalse(native.copy(commands = listOf("ask the agent: hello")).supported)
        assertTrue(native.copy(commands = listOf("http GET http://example.com/")).supported)
        val metadata = Catalog.parse(Catalog.write(listOf(native), "now")).single()
        assertTrue(metadata.supported)
        assertNotNull(Shared(widget("Text { text: 1; onTap: terminal(\"top\") }")).error)
    }
}
