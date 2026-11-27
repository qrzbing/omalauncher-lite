package dev.omalauncher.ui.files

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditorConfigTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun ownWidgetsThemesAndLayoutRoundTrip() {
        val widgets = tmp.newFolder("widgets")
        val themes = tmp.newFolder("themes")
        val home = tmp.newFolder("home")
        val roots = listOf(widgets, themes, home)
        val files = listOf(
            File(widgets, "clock.owl") to "widget \"clock\" { Text(\"12:00\") }",
            File(themes, "mine/colors.toml") to "accent = \"#ffffff\"",
            File(home, "layout.toml") to "columns = 4",
        )
        for ((file, text) in files) {
            saveEditorConfig(file.path, roots, text + "\n", crlf = true)
            assertEquals(text + "\r\n", file.readText())
            assertEquals(EditorFile.Text(text + "\n", crlf = true), readEditorConfig(file.path, roots))
        }
    }

    @Test fun rejectsOutsideAnotherAppAndParentTraversal() {
        val own = tmp.newFolder("standalone", "widgets")
        val original = tmp.newFolder("original", "widgets")
        val roots = listOf(own)
        for (path in listOf(File(original, "a.owl").path, File(own, "../outside.owl").path, own.path)) {
            assertThrows(IllegalArgumentException::class.java) { readEditorConfig(path, roots) }
            assertThrows(IllegalArgumentException::class.java) { saveEditorConfig(path, roots, "changed", false) }
        }
    }

    @Test fun saveRechecksSymlinkAfterOpening() {
        val own = tmp.newFolder("widgets")
        val outside = tmp.newFile("outside.owl").apply { writeText("unchanged") }
        val file = File(own, "clock.owl").apply { writeText("old") }
        assertEquals(EditorFile.Text("old", false), readEditorConfig(file.path, listOf(own)))
        file.delete()
        Files.createSymbolicLink(file.toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { saveEditorConfig(file.path, listOf(own), "new", false) }
        assertEquals("unchanged", outside.readText())
    }

    @Test fun failedReplacementPreservesExistingConfiguration() {
        val own = tmp.newFolder("widgets")
        val file = File(own, "clock.owl").apply { writeText("old") }
        File(own, ".clock.owl.tmp").mkdir()
        assertThrows(IOException::class.java) { saveEditorConfig(file.path, listOf(own), "new", false) }
        assertEquals("old", file.readText())
    }

    @Test fun saveFailureReachesTheCaller() {
        val own = tmp.newFolder("widgets")
        val blocked = File(own, "not-a-directory").apply { writeText("file") }
        assertThrows(IOException::class.java) { saveEditorConfig(File(blocked, "clock.owl").path, listOf(own), "new", false) }
    }
}
