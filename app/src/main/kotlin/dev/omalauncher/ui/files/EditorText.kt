package dev.omalauncher.ui.files

import dev.omalauncher.upgrade.writeAtomically
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** A text field lays out all of its text; cap configuration files at 1 MiB. */
internal const val EDITOR_MAX_BYTES = 1L shl 20

/** A file as the editor reads it. */
internal sealed interface EditorFile {
    /** [text] has LF line endings; [crlf] says whether to write CRLF back. A missing file is empty text. */
    data class Text(
        val text: String,
        val crlf: Boolean,
    ) : EditorFile

    data object TooBig : EditorFile

    /** Not UTF-8, or has NUL bytes: saving it as text would change it. */
    data object Binary : EditorFile
}

internal fun readEditorFile(file: File): EditorFile {
    if (!file.exists()) return EditorFile.Text("", crlf = false)
    if (file.length() > EDITOR_MAX_BYTES) return EditorFile.TooBig
    val bytes = file.readBytes()
    if (bytes.any { it == 0.toByte() }) return EditorFile.Binary
    val text =
        try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            return EditorFile.Binary
        }
    val crlf = "\r\n" in text
    return EditorFile.Text(if (crlf) text.replace("\r\n", "\n") else text, crlf)
}

internal fun encodeEditorText(
    text: String,
    crlf: Boolean,
): ByteArray = (if (crlf) text.replace("\n", "\r\n") else text).toByteArray()

/**
 * What the tab key inserts: the file's own indent (a tab, or the narrowest run
 * of spaces that starts a line), two spaces if nothing is indented yet.
 */
internal fun indentUnit(text: String): String {
    var narrowest = Int.MAX_VALUE
    for (line in text.lineSequence()) {
        if (line.startsWith('\t')) return "\t"
        val spaces = line.takeWhile { it == ' ' }.length
        if (spaces in 1 until narrowest && spaces < line.length) narrowest = spaces
    }
    return " ".repeat(if (narrowest in 2..8) narrowest else 2)
}

/** Notes use keyboard capitalization and autocorrect; code and configuration do not. */
internal fun isProse(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("md", "txt")

/** Offsets where each line starts; the first is 0. */
internal fun lineStarts(text: CharSequence): IntArray {
    var count = 1
    for (c in text) if (c == '\n') count++
    val starts = IntArray(count)
    var i = 1
    for ((offset, c) in text.withIndex()) if (c == '\n') starts[i++] = offset + 1
    return starts
}

/** The next match of [query] at or after [from] (case-insensitive), wrapping around; [backward] looks before [from] instead. */
internal fun findMatch(
    text: CharSequence,
    query: String,
    from: Int,
    backward: Boolean = false,
): Int? {
    if (query.isEmpty()) return null
    val s = text.toString()
    val hit =
        if (backward) {
            s.lastIndexOf(query, from - 1, ignoreCase = true).takeIf { from > 0 && it >= 0 } ?: s.lastIndexOf(query, ignoreCase = true)
        } else {
            s.indexOf(query, from, ignoreCase = true).takeIf { it >= 0 } ?: s.indexOf(query, ignoreCase = true)
        }
    return hit.takeIf { it >= 0 }
}

/** Resolve only this launcher's configuration directories, including links before opening or saving. */
internal fun editorConfigFile(path: String, roots: List<File>): File {
    val file = File(path).canonicalFile
    require(roots.any { file.toPath().startsWith(it.canonicalFile.toPath()) && file != it.canonicalFile })
    return file
}

internal fun readEditorConfig(path: String, roots: List<File>) = readEditorFile(editorConfigFile(path, roots))

/** Recheck the path on every save: a link may have changed since the file was opened. */
internal fun saveEditorConfig(path: String, roots: List<File>, text: String, crlf: Boolean) {
    val file = editorConfigFile(path, roots)
    file.parentFile?.mkdirs()
    writeAtomically(file, encodeEditorText(text, crlf))
}
