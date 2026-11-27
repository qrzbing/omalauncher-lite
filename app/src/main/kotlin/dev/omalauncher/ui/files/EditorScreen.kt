package dev.omalauncher.ui.files

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.storage.LauncherData
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.FrameWidth
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.KeyGap
import dev.omalauncher.ui.KeyRowHeight
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.PanelFrame
import dev.omalauncher.ui.PanelGap
import dev.omalauncher.ui.PanelIcon
import dev.omalauncher.ui.PanelSearchField
import dev.omalauncher.ui.PanelTitle
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.RepeatingKeyCap
import dev.omalauncher.ui.SectionLabel
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.extraKeysWanted
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys

/** The editor's word wrap and recently opened launcher configuration files. */
internal class EditorPrefs(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("editor", Context.MODE_PRIVATE)

    var wrap: Boolean
        get() = prefs.getBoolean("wrap", true)
        set(value) = prefs.edit().putBoolean("wrap", value).apply()

    val recent: List<String>
        get() = prefs.getString("recent", "").orEmpty().split('\n').filter { it.isNotEmpty() }

    fun opened(path: String) {
        val list = (listOf(path) + recent.filter { it != path }).take(MAX_RECENT)
        prefs.edit().putString("recent", list.joinToString("\n")).apply()
    }

    private companion object {
        const val MAX_RECENT = 20
    }
}

/**
 * Native editor for one launcher configuration file, with Android selection,
 * clipboard, keyboard and the additional keys used to edit code.
 */
@Composable
fun EditorScreen(
    path: String,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val roots = remember(context) { editorRoots(context) }
    val loaded by produceState<Result<EditorFile>?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { readEditorConfig(path, roots) } }
    }
    LaunchedEffect(path) { EditorPrefs(context).opened(path) }
    when (val file = loaded?.getOrNull()) {
        null ->
            loaded?.exceptionOrNull()?.let { error ->
                LaunchedEffect(error) {
                    Toast.makeText(context, resources.getString(R.string.editor_cant_read, path.substringAfterLast('/'), if (error is IllegalArgumentException) resources.getString(R.string.editor_config_only) else error.message), Toast.LENGTH_LONG).show()
                    onExit()
                }
            }
        is EditorFile.Text -> EditorBody(roots, path, file, onExit)
        EditorFile.TooBig, EditorFile.Binary -> LaunchedEffect(file) {
            Toast.makeText(context, resources.getString(R.string.editor_file_unsupported), Toast.LENGTH_LONG).show()
            onExit()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorBody(
    roots: List<File>,
    path: String,
    file: EditorFile.Text,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val prefs = remember { EditorPrefs(context) }
    val name = path.substringAfterLast('/')

    val state = remember { TextFieldState(file.text) }
    var saved by remember { mutableStateOf(file.text) }
    val dirty by remember { derivedStateOf { !state.text.contentEquals(saved) } }
    val indent = remember { indentUnit(file.text) }
    var wrap by remember { mutableStateOf(prefs.wrap) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val scroll = rememberScrollState()
    val editorFocus = remember { FocusRequester() }

    var query by remember { mutableStateOf<String?>(null) }
    var match by remember { mutableStateOf<TextRange?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    suspend fun save(): Boolean {
        val text = state.text.toString()
        val error =
            withContext(Dispatchers.IO) {
                runCatching {
                    saveEditorConfig(path, roots, text, file.crlf)
                }.exceptionOrNull()
            }
        if (error != null) {
            toast(resources.getString(R.string.editor_cant_save, name, error.message))
            return false
        }
        saved = text
        return true
    }

    fun close() {
        if (dirty) confirmClose = true else onExit()
    }

    /** Scrolls [offset]'s line a third of the way down the view, if it's off screen. */
    fun reveal(offset: Int) {
        val l = layout ?: return
        if (offset > l.layoutInput.text.length) return
        val top = l.getLineTop(l.getLineForOffset(offset))
        if (top >= scroll.value && l.getLineBottom(l.getLineForOffset(offset)) <= scroll.value + scroll.viewportSize) return
        scope.launch { scroll.animateScrollTo((top - scroll.viewportSize / 3f).toInt().coerceIn(0, scroll.maxValue)) }
    }

    fun find(backward: Boolean = false) {
        val q = query ?: return
        val from = if (backward) match?.start ?: state.selection.min else match?.end ?: state.selection.max
        val hit = findMatch(state.text, q, from, backward)
        if (hit == null) {
            match = null
            if (q.isNotEmpty()) toast(resources.getString(R.string.editor_not_found))
            return
        }
        match = TextRange(hit, hit + q.length).also { state.edit { selection = it } }
        reveal(hit)
    }

    fun closeFind() {
        query = null
        match = null
        editorFocus.requestFocus()
    }

    BackHandler {
        if (query != null) closeFind() else close()
    }

    // Keys start in the text, to type; Shift+Tab goes back up to the header.
    Column(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().padding(PanelGap).holdsKeys(start = editorFocus)) {
        val q = query
        PanelFrame(
            onClose = { if (q != null) closeFind() else close() },
            modifier = Modifier.weight(1f),
            title = {
                if (q != null) {
                    PanelSearchField(
                        value = q,
                        onValueChange = {
                            query = it
                            // Searching as you type, from where the last match began.
                            match = match?.let { m -> TextRange(m.start) }
                            find()
                        },
                        hint = stringResource(R.string.editor_find_hint),
                        onSearch = { find() },
                        autoCorrect = false,
                    )
                } else {
                    PanelTitle(if (dirty) stringResource(R.string.editor_title_unsaved, name) else name)
                }
            },
            actions = {
                if (q != null) {
                    PanelIcon(Icons.Chevron, stringResource(R.string.editor_previous_match)) { find(backward = true) }
                    PanelIcon(Icons.Chevron, stringResource(R.string.editor_next_match), rotation = 180f) { find() }
                } else {
                    if (dirty) BracketAction(stringResource(R.string.editor_save), Palette.accent) { scope.launch { save() } }
                    PanelIcon(Icons.Search, stringResource(R.string.editor_find)) { query = "" }
                    Box {
                        PanelIcon(Icons.More, stringResource(R.string.files_more)) { menuOpen = true }
                        if (menuOpen) {
                            MenuPopup(
                                listOf(
                                    stringResource(if (wrap) R.string.editor_no_wrap else R.string.editor_wrap) to {
                                        wrap = !wrap
                                        prefs.wrap = wrap
                                    },
                                ),
                                onDismiss = { menuOpen = false },
                            )
                        }
                    }
                }
            },
        ) {
            // Line numbers at the left and lines from the left in every language, as code is written.
            LeftToRight {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Gutter(state, layout, scroll, Modifier.fillMaxHeight())
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val viewport = maxWidth
                    val hScroll = rememberScrollState()
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .then(if (wrap) Modifier.fillMaxWidth() else Modifier.horizontalScroll(hScroll))
                            .drawBehind {
                                // The find match, marked even while the find field has the focus.
                                val m = match ?: return@drawBehind
                                val l = layout ?: return@drawBehind
                                if (m.max > l.layoutInput.text.length) return@drawBehind
                                translate(top = -scroll.value.toFloat()) {
                                    drawPath(l.getPathForRange(m.min, m.max), Palette.accent.copy(alpha = 0.35f))
                                }
                            },
                    ) {
                        val prose = isProse(name)
                        BasicTextField(
                            state = state,
                            modifier =
                                Modifier
                                    .fillMaxHeight()
                                    .then(if (wrap) Modifier.fillMaxWidth() else Modifier.widthIn(min = viewport))
                                    .focusRequester(editorFocus),
                            // Each line in its own direction, from the left: Arabic prose still reads right to left.
                            textStyle = Mono.copy(fontSize = TextSize.Large, textAlign = TextAlign.Left),
                            keyboardOptions =
                                KeyboardOptions(
                                    capitalization = if (prose) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
                                    autoCorrectEnabled = prose,
                                ),
                            lineLimits = TextFieldLineLimits.MultiLine(),
                            onTextLayout = { result -> layout = result() },
                            cursorBrush = SolidColor(Palette.accent),
                            scrollState = scroll,
                        )
                    }
                }
            }
            }
        }
        if (extraKeysWanted()) {
            EditorKeys(state, { layout }, indent, Modifier.padding(top = PanelGap)) { reveal(state.selection.end) }
        }
    }

    if (confirmClose) {
        // Keys start on save: Enter right away shouldn't throw the changes away.
        val saveFocus = remember { FocusRequester() }
        DialogFrame(onDismiss = { confirmClose = false }, start = saveFocus) {
            BasicText(stringResource(R.string.editor_save_confirm, name), style = Mono.copy(fontSize = TextSize.Title))
            BasicText(stringResource(R.string.editor_save_confirm_message), style = Mono.copy(color = Palette.muted))
            // Cancel is a tap outside or back; three actions don't fit a phone's dialog.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BracketAction(stringResource(R.string.editor_discard), Palette.red) {
                    confirmClose = false
                    onExit()
                }
                Box(Modifier.focusRequester(saveFocus)) {
                    BracketAction(stringResource(R.string.editor_save), Palette.accent) {
                        confirmClose = false
                        scope.launch { if (save()) onExit() }
                    }
                }
            }
        }
    }
}

/** Line numbers, kept level with the text as it scrolls; the cursor's line in the accent color. */
@Composable
private fun Gutter(
    state: TextFieldState,
    layout: TextLayoutResult?,
    scroll: ScrollState,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = Mono.copy(color = Palette.muted, fontSize = TextSize.Large)
    val text = state.text
    val starts = remember(text) { lineStarts(text) }
    // The widest number, then the gap to the text.
    val width = with(density) { measurer.measure("0".repeat(starts.size.toString().length), style).size.width.toDp() } + 8.dp
    val cursor = state.selection.start
    Canvas(modifier.width(width).reachLeft(GutterReach).clipToBounds()) {
        val l = layout ?: return@Canvas
        // The layout trails an edit by a frame; draw only lines it already has.
        val length = l.layoutInput.text.length
        val top = scroll.value.toFloat()
        val first = l.getLineStart(l.getLineForVerticalPosition(top))
        var i = starts.binarySearch(first).let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)
        val current = starts.binarySearch(cursor).let { if (it >= 0) it else -it - 2 }
        while (i < starts.size && starts[i] <= length) {
            val y = l.getLineTop(l.getLineForOffset(starts[i])) - top
            if (y > size.height) break
            val number = measurer.measure((i + 1).toString(), if (i == current) style.copy(color = Palette.accent) else style)
            drawText(number, topLeft = Offset(size.width - number.size.width - 8.dp.toPx(), y))
            i++
        }
    }
}

/** How far the line numbers reach into the panel's padding, so they don't take more room than they need. */
private val GutterReach = 4.dp

/** Draws the element [by] further left, into its parent's padding, taking that much less room. */
private fun Modifier.reachLeft(by: Dp) =
    layout { measurable, constraints ->
        val reach = by.roundToPx()
        val placeable = measurable.measure(constraints)
        layout((placeable.width - reach).coerceAtLeast(0), placeable.height) { placeable.place(-reach, 0) }
    }

/** One key above the keyboard: a label, or [icon] turned [rotation] degrees. */
private class EditorKey(
    val label: String,
    val icon: ImageVector? = null,
    val rotation: Float = 0f,
    val repeats: Boolean = false,
    val action: () -> Unit,
)

/**
 * The keys a phone keyboard lacks for code: tab, line start and end, arrows
 * (fine cursor moves are fiddly by touch), undo and redo. These keys never take
 * the focus, so the keyboard stays up.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorKeys(
    state: TextFieldState,
    layout: () -> TextLayoutResult?,
    indent: String,
    modifier: Modifier,
    /** After a move, to keep the cursor in view. */
    onMoved: () -> Unit,
) {
    fun moveTo(offset: Int) {
        state.edit { selection = TextRange(offset.coerceIn(0, length)) }
        onMoved()
    }

    fun vertical(down: Boolean) {
        val l = layout() ?: return
        val at = state.selection.end
        if (at > l.layoutInput.text.length) return
        val line = l.getLineForOffset(at)
        val target = line + if (down) 1 else -1
        when {
            target < 0 -> moveTo(0)
            target >= l.lineCount -> moveTo(state.text.length)
            else -> {
                val x = l.getHorizontalPosition(at, usePrimaryDirection = true)
                val y = (l.getLineTop(target) + l.getLineBottom(target)) / 2
                moveTo(l.getOffsetForPosition(Offset(x, y)))
            }
        }
    }

    val keys =
        listOf(
            EditorKey("tab") {
                val sel = state.selection
                state.edit {
                    replace(sel.min, sel.max, indent)
                    selection = TextRange(sel.min + indent.length)
                }
                onMoved()
            },
            EditorKey("home") {
                // To the line's first non-blank character, then to column 0.
                val text = state.text
                val at = state.selection.end
                val start = text.lastIndexOf('\n', at - 1) + 1
                var content = start
                while (content < text.length && (text[content] == ' ' || text[content] == '\t')) content++
                moveTo(if (at == content) start else content)
            },
            EditorKey(stringResource(R.string.editor_key_left), Icons.Chevron, -90f, repeats = true) {
                val sel = state.selection
                if (!sel.collapsed) moveTo(sel.min) else moveTo(sel.start - if (sel.start >= 2 && state.text[sel.start - 1].isLowSurrogate()) 2 else 1)
            },
            EditorKey(stringResource(R.string.editor_key_up), Icons.Chevron, 0f, repeats = true) { vertical(down = false) },
            EditorKey(stringResource(R.string.editor_key_down), Icons.Chevron, 180f, repeats = true) { vertical(down = true) },
            EditorKey(stringResource(R.string.editor_key_right), Icons.Chevron, 90f, repeats = true) {
                val sel = state.selection
                if (!sel.collapsed) moveTo(sel.max) else moveTo(sel.end + if (sel.end < state.text.length && state.text[sel.end].isHighSurrogate()) 2 else 1)
            },
            EditorKey("end") {
                val text = state.text
                val at = state.selection.end
                moveTo(text.indexOf('\n', at).let { if (it < 0) text.length else it })
            },
            EditorKey(stringResource(R.string.editor_key_undo), Icons.Undo, repeats = true) {
                state.undoState.undo()
                onMoved()
            },
            EditorKey(stringResource(R.string.editor_key_redo), Icons.Redo, repeats = true) {
                state.undoState.redo()
                onMoved()
            },
        )
    Row(
        modifier
            .fillMaxWidth()
            .frame(FrameWidth, Palette.border, Palette.background, radius = 12.dp)
            .padding(KeyGap)
            .height(KeyRowHeight),
    ) {
        for (key in keys) RepeatingKeyCap(key.label, key.icon, key.rotation, key.repeats, Modifier.weight(1f).fillMaxHeight().padding(KeyGap), key.action)
    }
}

/**
 * Configuration files and recents. A pick opens in an editor task of its own.
 */
@Composable
fun EditorHome(
    runtime: Runtime,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val configOnly = stringResource(R.string.editor_config_only)
    val roots = remember(context) { editorRoots(context) }
    val recent by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) { (EditorPrefs(context).recent + roots.flatMap { dir ->
            dir.walkTopDown().onEnter { it == dir || !it.name.startsWith('.') }.filter {
                it.isFile && it.extension.lowercase() in setOf("owl", "toml", "json", "css", "conf", "ini", "xml")
            }.map { it.absolutePath }.toList()
        }).distinct().filter { runCatching { editorConfigFile(it, roots).isFile }.getOrDefault(false) } }
    }
    var newFile by remember { mutableStateOf(false) }

    fun open(path: String) {
        runtime.edit(path)
        onExit()
    }

    BackHandler(onBack = onExit)
    // Keys start on the close mark, as in the launcher's panels.
    val close = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().padding(PanelGap)) {
        PanelFrame(
            onClose = onExit,
            modifier = Modifier.holdsKeys(start = close),
            closeFocus = close,
            title = { PanelTitle(stringResource(R.string.editor_home_title)) },
            actions = {
                BracketAction(stringResource(R.string.editor_new), Palette.accent) { newFile = true }
            },
            contentWidth = ReadingWidth,
        ) {
            SectionLabel(stringResource(R.string.editor_configs))
            if (recent.isEmpty()) {
                BasicText(stringResource(R.string.editor_recent_empty), Modifier.padding(vertical = 8.dp), style = Mono.copy(color = Palette.muted))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(recent) { path ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .frame(0.dp, Palette.accent, Palette.surface, radius = 12.dp)
                            .clickable { open(path) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(Icons.TextFile, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.muted))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            BasicText(path.substringAfterLast('/'), style = Mono.copy(fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            BasicText(
                                File(path).parent.orEmpty(),
                                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    if (newFile) {
        TextDialog(
            stringResource(R.string.files_new_file),
            LauncherData.widgetsDir(context).absolutePath + "/",
            stringResource(R.string.files_create),
            hint = stringResource(R.string.editor_new_file_hint),
            onDismiss = { newFile = false },
        ) { path ->
            newFile = false
            if (path.endsWith('/')) return@TextDialog
            val candidate = if (path.startsWith('/')) path else File(LauncherData.widgetsDir(context), path).absolutePath
            runCatching { editorConfigFile(candidate, roots) }.onSuccess { open(it.absolutePath) }.onFailure {
                Toast.makeText(context, configOnly, Toast.LENGTH_LONG).show()
            }
        }
    }
}

private fun editorRoots(context: Context) = listOf(
    LauncherData.widgetsDir(context), LauncherData.userThemesDir(context),
    LauncherData.styleDir(context), LauncherData.homeDir(context), LauncherData.omarchyDir(context),
)
