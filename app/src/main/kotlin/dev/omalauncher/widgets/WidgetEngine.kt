package dev.omalauncher.widgets

import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import dev.omalauncher.widgets.lang.sha256Hex
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.os.FileObserver
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.BuildConfig
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.Runtime
import dev.omalauncher.ui.Palette
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.phoneLanguage
import dev.omalauncher.widgets.market.Shared
import dev.omalauncher.widgets.runtime.WidgetInstance
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

class WidgetSpec(
    val file: File,
    val name: String,
    val page: Int,
    val order: Int,
    val program: Program?,
    val error: String? = null,
    val size: Pair<Int, Int>? = null,
    val minSize: Pair<Int, Int> = 1 to 1,
    val stamp: Long = 0,
    val kind: OwlKind = OwlKind.Widget,
) {
    val isFace get() = kind == OwlKind.Face

    fun onPage(page: Int) = WidgetSpec(file, name, page, order, program, error, size, minSize, stamp, kind)
}

fun List<WidgetSpec>.app(file: String) = firstOrNull { it.file.name == file && it.kind == OwlKind.App }

class WidgetEngine(
    private val context: Context,
    private val runtime: Runtime,
) {
    val dir = LauncherData.widgetsDir(context)
    private val errorDir get() = File(dir, ".errors")

    private val limits by lazy { BuildLimits.of(context) }
    private val checkDir get() = File(dir, ".check")
    private val previewDir get() = File(dir, ".preview")

    private val hashes = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val stateDir = File(context.filesDir, "widget-state")
    val specs = mutableStateListOf<WidgetSpec>()
    private val instances = mutableStateMapOf<String, WidgetInstance>()
    val layout = WidgetLayout(context)
    val shortcuts = Shortcuts(context, layout)

    val home =
        HomeStore(context, this, runtime).also { home ->
            layout.onSave = home::changed
            shortcuts.onSave = home::changed
        }
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e("widgets", "a widget's job failed", e) })
    private val services = WidgetServices(context, runtime, scope)
    var launcherAction by services::launcherAction

    internal var appHandlers by services::appHandlers

    var view by services::view

    val airpods get() = services.airpods

    val volume get() = services.volume

    val calls get() = services.calls

    val sms get() = services.sms
    val media get() = services.media

    val market = Market(this, OwlKind.Widget)
    val faceMarket = Market(this, OwlKind.Face)
    val appMarket = Market(this, OwlKind.App)
    val panelMarket = Market(this, OwlKind.Panel)

    val markets get() = listOf(market, faceMarket, appMarket, panelMarket)

    fun market(kind: OwlKind) = markets.firstOrNull { it.kind == kind } ?: market

    var updating by mutableStateOf(false)
        private set

    var updateError by mutableStateOf<String?>(null)
        private set

    fun checkUpdates() {
        scope.launch { for (m in markets) m.refresh() }
    }

    fun updateAll() {
        if (updating) return
        updating = true
        updateError = null
        scope.launch {
            try {
                for (m in markets) {
                    for (e in m.updates.filterNot(m::edited)) {
                        m.install(e, page = 0)?.let { updateError = "${e.name}: $it" }
                    }
                }
            } finally {
                updating = false
            }
        }
    }
    private var started by mutableIntStateOf(0)

    val visible get() = started > 0

    fun homeStarted() {
        started++
    }

    fun homeStopped() {
        started = (started - 1).coerceAtLeast(0)
    }
    var openScreen by mutableStateOf<String?>(null)
    fun persistedFile(name: String) = File(stateDir, "$name.json")

    @MainThread
    fun reloadPersisted(name: String) {
        instances[name]?.reloadPersisted()
    }

    fun isApp(name: String) = instances[name]?.program?.kind == OwlKind.App

    fun appInstance(name: String): Pair<WidgetSpec, WidgetInstance>? {
        val spec = specs.app(name) ?: return null
        return instances[name]?.takeIf { it.program.kind == OwlKind.App }?.let { spec to it }
    }

    private val shownApps = mutableStateMapOf<String, Int>()

    fun appStarted(name: String) {
        shownApps[name] = (shownApps[name] ?: 0) + 1
    }

    fun appStopped(name: String) {
        val n = (shownApps[name] ?: 0) - 1
        if (n > 0) shownApps[name] = n else shownApps.remove(name)
    }

    val appCloses = MutableSharedFlow<String>(extraBufferCapacity = 4)
    fun apps(): List<WidgetSpec> = specs.filter { it.kind == OwlKind.App && it.program != null }
    fun panels(): List<WidgetSpec> = specs.filter { it.kind == OwlKind.Panel && it.file.name != STOCK_DRAWER }

    fun drawerPanel(): String? = listOf(LauncherStyle.style[Style.SWIPE_UP], DRAWER, STOCK_DRAWER).firstOrNull { panelInstance(it) != null }

    fun panelInstance(name: String): Pair<WidgetSpec, WidgetInstance>? {
        val spec = specs.firstOrNull { it.file.name == name && it.kind == OwlKind.Panel } ?: return null
        return instances[name]?.takeIf { it.program.kind == OwlKind.Panel }?.let { spec to it }
    }

    var shownPanels by mutableStateOf(emptySet<String>())

    val panelCloses = MutableSharedFlow<String>(extraBufferCapacity = 4)

    private fun gesturePanels() = setOfNotNull(drawerPanel(), LauncherStyle.style[Style.SWIPE_DOWN])
    fun stripSpec(): WidgetSpec? = listOf(STRIP, STOCK_STRIP).firstNotNullOfOrNull { name -> specs.firstOrNull { it.file.name == name && it.kind == OwlKind.Strip && it.program != null } }

    fun stripInstance(): WidgetInstance? = stripSpec()?.let(::instance)

    var stripVertical by mutableStateOf(false)

    private val stripPrefs = LauncherData.prefs(context)

    var stripHeightPx by mutableIntStateOf(stripPrefs.getInt(STRIP_HEIGHT, -1))
        private set
    var stripWidthPx by mutableIntStateOf(stripPrefs.getInt(STRIP_WIDTH, -1))
        private set

    fun stripMeasured(
        vertical: Boolean,
        px: Int,
    ) {
        if (px == if (vertical) stripWidthPx else stripHeightPx) return
        if (vertical) stripWidthPx = px else stripHeightPx = px
        stripPrefs.edit { putInt(if (vertical) STRIP_WIDTH else STRIP_HEIGHT, px) }
    }

    fun onHome(spec: WidgetSpec) = spec.kind == OwlKind.Widget || spec.kind == OwlKind.Face

    fun screenInstance(): Pair<WidgetSpec, WidgetInstance>? {
        val name = openScreen ?: return null
        val spec = specs.firstOrNull { it.file.name == name } ?: return null
        return instance(spec)?.takeIf { it.program.screen != null }?.let { spec to it }
    }

    var activePage by mutableIntStateOf(1)

    fun setPage(
        fileName: String,
        page: Int,
    ) = layout.setPage(fileName, page)

    fun show(screen: Screen, scrolling: Boolean = layout.scrolling) {
        val changedMode = scrolling != layout.scrolling
        if (changedMode) layout.scroll(scrolling, Screen.entries.associateWith { itemsByPageOn(it).values.flatten() })
        val seeding = screen == Screen.UNFOLDED && loaded && !layout.has(screen)
        if (seeding) seedUnfoldedScreen()
        if (layout.screen == screen) {
            if (seeding || changedMode) repage()
            return
        }
        layout.show(screen)
        repage()
    }

    private fun seedUnfoldedScreen() {
        val main = itemsByPageOn(Screen.MAIN).values.flatten()
        val minWidth = main.associate { it.key to it.minSize.first }
        val seed =
            seedUnfolded(
                main.map { Triple(it.key, it.page, layout.cell(it.key, Screen.MAIN)) },
                layout.columnsOf(Screen.MAIN),
                layout.columnsOf(Screen.UNFOLDED),
                fixedSize = { key -> main.any { it.key == key && (it is Shortcut || it is Folder) } },
            ) { minWidth[it] ?: 1 }
        layout.seed(Screen.UNFOLDED, seed)
    }

    private fun repage() {
        for (i in specs.indices) {
            val spec = specs[i]
            val page = layout.pageOn(spec.file.name, spec.program?.page ?: if (spec.isFace) FACE_PAGE else 1)
            if (spec.page != page) specs[i] = spec.onPage(page)
        }
    }

    fun placedOnPhone(item: HomeItem) = item !is WidgetItem || layout.page(item.key) != null

    fun moveToFreePage(item: HomeItem): Int {
        val page =
            if (item.isFace && item.page <= FACE_PAGE) {
                newFacePage()
            } else {
                pages.firstOrNull { it > item.page && layout.claim(item, itemsOn(it)) } ?: ((pages.maxOrNull() ?: 1) + 1)
            }
        moveToPage(item, page)
        return page
    }

    fun newFacePage() = minOf(pages.minOrNull() ?: 1, FACE_PAGE + 1) - 1

    fun arrangePages(order: List<Int>) {
        if (!loaded || order.sorted() != pages) return
        val first = order.indexOfFirst { p -> itemsOn(p).any { !it.isFace } }.let { if (it < 0) order.size else it }
        val moves = order.mapIndexed { i, p -> itemsOn(p) to i - first + 1 }
        for ((items, to) in moves) for (item in items) if (item.page != to) moveToPage(item, to)
    }

    fun removePage(page: Int) {
        if (!loaded) return
        for (item in itemsOn(page)) {
            when (item) {
                is WidgetItem -> removeWidget(item.spec)
                is Shortcut, is Folder -> shortcuts.remove(item.key)
            }
            layout.remove(item.key)
        }
        arrangePages(pages)
    }

    fun moveToPage(
        item: HomeItem,
        page: Int,
        screen: Screen = layout.screen,
    ) {
        when (item) {
            is WidgetItem -> if (screen == layout.screen) placeOnPage(item.key, page) else layout.setPage(item.key, page, screen)
            is Shortcut, is Folder -> shortcuts.move(item.key, page, screen)
        }
    }

    fun placeOnPage(
        fileName: String,
        page: Int,
    ) {
        setPage(fileName, page)
        val i = specs.indexOfFirst { it.file.name == fileName }
        if (i >= 0) specs[i] = specs[i].onPage(page)
    }
    private val bundledFiles by lazy {
        listOf("widgets", "widgets/examples").flatMap { context.assets.list(it).orEmpty().filter { n -> n.endsWith(".owl") } }.toSet()
    }

    fun isOwnWidget(spec: WidgetSpec): Boolean {
        val name = spec.file.name
        return name !in bundledFiles && !name.startsWith(Shared.FILE_PREFIX) &&
            markets.none { m -> m.installed.values.any { i -> i.files.any { it.file == name } } }
    }
    fun sharedWidgetIsSame(shared: Shared): Boolean? = File(dir, shared.fileName).takeIf { it.exists() }?.let { it.readText() == shared.text }

    suspend fun addSharedWidget(
        shared: Shared,
        page: Int,
    ) = withContext(Dispatchers.IO) {
        Compiler.compile(shared.text)
        val name = shared.fileName
        if (!File(dir, name).exists()) setPage(name, if (OwlKind.of(shared.text) == OwlKind.Face) newFacePage() else page)
        File(dir, name).writeText(shared.text)
    }

    fun removeWidget(spec: WidgetSpec) {
        val trash = File(dir, ".removed").apply { mkdirs() }
        spec.file.renameTo(File(trash, spec.file.name))
        instances.remove(spec.file.name)?.stop()
        if (spec.kind == OwlKind.App) dropAppTasks(setOf(spec.file.name))
        if (openScreen == spec.file.name) openScreen = null
        shortcuts.removeOwl(spec)
        specs.remove(spec)
        forget(spec.file.name)
    }
    private fun dropAppTasks(names: Set<String>) {
        val hidden = names.filter { (shownApps[it] ?: 0) == 0 }
        if (hidden.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                for (task in context.getSystemService(android.app.ActivityManager::class.java).appTasks) {
                    val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: continue
                    if (data.scheme == "owl" && data.schemeSpecificPart in hidden) runCatching { task.finishAndRemoveTask() }
                }
            }
        }
    }

    private fun forget(fileName: String) {
        layout.remove(fileName)
        File(stateDir, "$fileName.json").delete()
        File(stateDir, "$fileName.secret").delete()
        hashes.remove(fileName)
        File(checkDir, "$fileName.txt").delete()
        writeError(File(dir, fileName), null)
        File(previewDir, "$fileName.png").delete()
        File(previewDir, "$fileName.screen.png").delete()
    }

    fun itemsOn(page: Int): List<HomeItem> = itemsByPage[page].orEmpty()

    fun itemsByPageOn(screen: Screen): Map<Int, List<HomeItem>> {
        if (screen == layout.screen) return itemsByPage
        val widgets = specs.filter(::onHome).map { spec -> WidgetItem(spec.onPage(layout.pageOn(spec.file.name, spec.program?.page ?: if (spec.isFace) FACE_PAGE else 1, screen))) }
        return (widgets + shortcuts.onGrid(screen)).groupBy { it.page }
    }

    private val itemsByPage by derivedStateOf {
        (specs.filter(::onHome).map(::WidgetItem) + shortcuts.onGrid()).groupBy { it.page }
    }

    private val pageList by derivedStateOf {
        (specs.filter(::onHome).map { it.page } + shortcuts.onGrid().map { it.page }).distinct().sorted().ifEmpty { listOf(1) }
    }

    val pages: List<Int> get() = pageList

    fun instance(spec: WidgetSpec): WidgetInstance? = instances[spec.file.name]?.takeIf { it.program === spec.program }

    fun tap(spec: WidgetSpec) {
        val inst = instance(spec) ?: return
        spec.program?.onTap?.run(inst.root, emptyList())
    }

    private val changes = Channel<Boolean>(Channel.CONFLATED)

    private var language = phoneLanguage()
    @Suppress("unused")
    private var observer: FileObserver? = null
    @Suppress("unused")
    private var checkObserver: FileObserver? = null

    fun stopForRestore() {
        home.stopForRestore()
        observer?.stopWatching()
        observer = null
        checkObserver?.stopWatching()
        checkObserver = null
    }

    fun start() {
        show(layout.screen, runtime.style.style[Style.VERTICAL_SCROLL])
        scope.launch {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                checkDir.mkdirs()
                markets.forEach { it.load() }
            }
            checkObserver =
                object : FileObserver(checkDir, CLOSE_WRITE or MOVED_TO) {
                    override fun onEvent(
                        event: Int,
                        path: String?,
                    ) {
                        if (path != null && path.endsWith(".themes") && BuildConfig.DEBUG) {
                            val file = File(checkDir, path)
                            val screens = runCatching { file.readLines() }.getOrDefault(emptyList()).map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
                            file.delete()
                            scope.launch { previewThemes(path.removeSuffix(".themes"), screens) }
                            return
                        }
                        if (path == null || !path.endsWith(".want")) return
                        val want = File(checkDir, path)
                        val hash = runCatching { want.readText().trim() }.getOrNull()
                        want.delete()
                        val name = path.removeSuffix(".want")
                        scope.launch { if (hash != null && hashes[name] == hash) requestPreview(name) }
                    }
                }.also { it.startWatching() }
            launch { for (name in previewQueue) preview(name) }
            observer =
                object : FileObserver(dir, CLOSE_WRITE or MOVED_TO or MOVED_FROM or DELETE or CREATE) {
                    override fun onEvent(
                        event: Int,
                        path: String?,
                    ) {
                        if (path != null && path.endsWith(".owl")) changes.trySend(true)
                    }
                }.also { it.startWatching() }
            launch {
                snapshotFlow { loaded }.first { it }
                snapshotFlow { runtime.style.style[Style.COLUMNS] }.collect { layout.regrid(it, itemsByPageOn(Screen.MAIN).values.toList()) }
            }
            launch {
                snapshotFlow { loaded }.first { it }
                snapshotFlow { runtime.style.style[Style.UNFOLDED_COLUMNS] }.collect { layout.regrid(it, itemsByPageOn(Screen.UNFOLDED).values.toList(), Screen.UNFOLDED) }
            }
            launch { AppLanguage.language.drop(1).collect { changes.trySend(false) } }
            context.registerComponentCallbacks(
                object : ComponentCallbacks {
                    override fun onConfigurationChanged(newConfig: Configuration) {
                        if (phoneLanguage() != language) changes.trySend(false)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onLowMemory() = Unit
                },
            )
            changes.trySend(false)
            for (written in changes) {
                if (written) delay(200)
                changes.tryReceive()
                val files = withContext(Dispatchers.IO) { widgetFiles() }
                if (!loaded) reload(withContext(Dispatchers.IO) { files.filter { !isApp(it) } }, complete = false)
                reload(files)
            }
        }
    }

    private fun widgetFiles() = dir.listFiles { f -> (!f.name.startsWith(".") || f.name == STOCK_DRAWER || f.name == STOCK_STRIP) && f.extension == "owl" }.orEmpty().sortedBy { it.name }
    @WorkerThread
    private fun isApp(file: File) = runCatching { OwlKind.of(file.readText()) == OwlKind.App }.getOrDefault(false)

    private val unsized = HashSet<String>()

    private suspend fun reload(
        files: List<File>,
        complete: Boolean = true,
    ) {
        val relanguaged = phoneLanguage() != language
        language = phoneLanguage()
        val old = specs.associateBy { it.file.name }
        val parsed =
            withContext(Dispatchers.IO) {
                files.map { f -> async { old[f.name]?.takeIf { !relanguaged && it.stamp == f.lastModified() } ?: compile(f, old[f.name]) } }.awaitAll()
            }
        unsized.retainAll(parsed.mapTo(HashSet()) { it.file.name })
        for (spec in parsed) {
            val name = spec.file.name
            if (spec.program == null) {
                if (old[name] == null && Screen.entries.none { layout.cell(name, it) != null }) unsized += name
            } else if (unsized.remove(name) && spec.size != null) {
                for (screen in Screen.entries) layout.clearCell(name, screen)
            }
        }
        val changed = parsed.filter { old[it.file.name] !== it }.map { it.file.name }
        specs.clear()
        specs += parsed.sortedWith(compareBy({ it.page }, { it.order }, { it.file.name }))
        val previous = HashMap(instances)
        instances.clear()
        for (spec in parsed) {
            val program = spec.program ?: continue
            val prev = previous.remove(spec.file.name)
            if (prev?.program === program) {
                instances[spec.file.name] = prev
                continue
            }
            prev?.stop()
            val name = spec.file.name
            val inst =
                WidgetInstance(
                    program,
                    services,
                    { message -> writeError(spec.file, message, append = true) },
                    File(stateDir, "$name.json"),
                    File(stateDir, "$name.secret"),
                    onScreen = { open ->
                        when {
                            program.kind == OwlKind.App -> if (!open) appCloses.tryEmit(name)
                            program.kind == OwlKind.Panel -> if (!open) panelCloses.tryEmit(name)
                            open -> openScreen = name
                            openScreen == name -> openScreen = null
                        }
                    },
                    foreground = { (shownApps[name] ?: 0) > 0 || openScreen == name || name in shownPanels },
                    onRetract = { message -> retractError(spec.file, message) },
                )
            prev?.let(inst::adopt)
            instances[spec.file.name] = inst
            inst.start(scope) { isLive(specs.firstOrNull { it.file.name == name } ?: spec) }
        }
        if (openScreen?.let { instances[it]?.program?.screen } == null) openScreen = null
        previous.values.forEach { it.stop() }
        dropAppTasks(previous.filterValues { it.program.kind == OwlKind.App }.keys.toSet())
        if (old.isNotEmpty() && files.isNotEmpty()) {
            for (name in old.keys - parsed.map { it.file.name }.toSet()) forget(name)
        }
        if (allLoaded) changed.forEach(::requestPreview)
        if (!loaded) {
            loaded = true
            val first = pages.firstOrNull { p -> itemsOn(p).any { !it.isFace } }
            if (first != null && first != 1) arrangePages(pages)
        }
        if (!complete) return
        if (!allLoaded) {
            runtime.drawOwlIcons(parsed.filter { it.kind == OwlKind.App })
            allLoaded = true
            home.loaded()
        }
    }

    var loaded by mutableStateOf(false)
        private set

    var allLoaded by mutableStateOf(false)
        private set

    private val previews = Previews(context)
    private val previewQueue = Channel<String>(Channel.UNLIMITED)
    private val queued = HashSet<String>()

    private val previewing = mutableStateListOf<String>()

    @MainThread
    private fun requestPreview(name: String) {
        if (queued.add(name)) previewQueue.trySend(name)
    }

    private suspend fun preview(name: String) {
        queued.remove(name)
        val spec = specs.firstOrNull { it.file.name == name } ?: return
        val program = spec.program ?: return
        val hash = hashes[name] ?: return
        val skip =
            when {
                program.browser -> "Browser tiles aren't previewed"
                instance(spec) == null -> "it isn't running"
                else -> null
            }
        if (skip != null) {
            writeCheck(spec.file, hash, "ok", "preview-skipped $hash $skip")
            return
        }
        val inst = instance(spec)!!
        if (!onHome(spec)) return previewView(spec, inst, hash)
        val cells = tileCells(spec)
        val (w, h) = if (spec.isFace) layout.pagePx(context.resources.displayMetrics) else layout.tilePx(cells, context.resources.displayMetrics)
        previewing += name
        val loaded = loadedOf(inst)
        var screen: String? = null
        val ok =
            try {
                previews.render(spec, inst, shownCells(cells), w, h, File(previewDir, "$name.png"), loaded).also {
                    if (it && program.screen != null) {
                        val dm = context.resources.displayMetrics
                        if (previews.renderScreen(spec, inst, dm.widthPixels, dm.heightPixels, File(previewDir, "$name.screen.png"), loaded)) {
                            screen = "screen $hash ${dm.widthPixels}x${dm.heightPixels}"
                        }
                    }
                }
            } finally {
                previewing.remove(name)
            }
        if (hashes[name] != hash) return
        val line = if (ok) shownCells(cells).let { (c, r) -> "preview $hash ${c}x$r ${w}x$h" } else "preview-skipped $hash rendering failed"
        val home = if (spec.isFace) null else layout.cell(name)?.let { "home $hash ${it.x} ${it.y} ${it.w} ${it.h}" }
        writeCheck(spec.file, hash, "ok", listOfNotNull(line, screen, home).joinToString("\n"))
    }

    private fun tileCells(spec: WidgetSpec) = (if (spec.isFace) layout.grid ?: (layout.columns to 12) else null) ?: layout.cell(spec.file.name)?.let { it.w to it.h } ?: spec.size?.let { (w, h) -> w.coerceIn(1, layout.columns) to h.coerceAtLeast(1) } ?: (3 to 3)

    private fun shownCells(cells: Pair<Int, Int>) = if (layout.turned) cells.second to cells.first else cells

    private fun loadedOf(inst: WidgetInstance): suspend () -> Unit = { snapshotFlow { inst.loaded() }.first { it } }

    private suspend fun previewView(
        spec: WidgetSpec,
        inst: WidgetInstance,
        hash: String,
    ) {
        val name = spec.file.name
        val dm = context.resources.displayMetrics
        previewing += name
        val ok =
            try {
                previews.renderScreen(spec, inst, dm.widthPixels, dm.heightPixels, File(previewDir, "$name.screen.png"), loadedOf(inst))
            } finally {
                previewing.remove(name)
            }
        if (hashes[name] != hash) return
        val tile =
            "preview-skipped $hash " +
                when (spec.kind) {
                    OwlKind.Panel -> "a panel has no tile"
                    OwlKind.Strip -> "the strip has no tile"
                    else -> "an app has no tile"
                }
        writeCheck(spec.file, hash, "ok", if (ok) "$tile\nscreen $hash ${dm.widthPixels}x${dm.heightPixels}" else "$tile; rendering its screen failed")
    }
    private suspend fun previewThemes(
        name: String,
        screens: List<String> = emptyList(),
    ) {
        val spec = specs.firstOrNull { it.file.name == name } ?: return
        val inst = instance(spec) ?: return
        val cells = tileCells(spec)
        val (w, h) = if (spec.isFace) layout.pagePx(context.resources.displayMetrics) else layout.tilePx(cells, context.resources.displayMetrics)
        val themes = withContext(Dispatchers.IO) { runtime.themes.bundled }
        val before = Palette.current
        val dir = File(previewDir, "themes")
        previewing += name
        try {
            val loaded = loadedOf(inst)
            withTimeoutOrNull(30_000) { loaded() }
            val dm = context.resources.displayMetrics
            var full = false
            for ((n, screen) in screens.ifEmpty { listOf("") }.withIndex()) {
                for ((state, value) in assignments(screen)) {
                    if (state == "wait") {
                        delay((value.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 300.0).times(1000).toLong())
                        continue
                    }
                    if (state == "screen" && spec.kind == OwlKind.Widget) {
                        full = value == "true" && inst.program.screen != null
                        if (value == "true" && !full) Log.w("widgets", "preview screen ${n + 1} of $name: it has no screen { }; drawing the tile")
                        continue
                    }
                    inst.setState(state, Json.parseOrText(value))?.let { Log.w("widgets", "preview screen ${n + 1} of $name: $it") }
                }
                if (screen.isNotEmpty()) {
                    delay(SCREEN_SETTLE_MS)
                    withTimeoutOrNull(30_000) { loaded() }
                }
                val ready: suspend () -> Unit = {}
                for (theme in themes) {
                    Palette.apply(theme.colors)
                    val out = File(dir, "${theme.name}/$name${if (n > 0) ".${n + 1}" else ""}.png")
                    if (!onHome(spec) || full) {
                        previews.renderScreen(spec, inst, dm.widthPixels, dm.heightPixels, out, ready)
                    } else {
                        previews.render(spec, inst, shownCells(cells), w, h, out, ready)
                    }
                }
            }
        } finally {
            Palette.restore(before)
            previewing.remove(name)
        }
        withContext(Dispatchers.IO) { File(dir, "$name.done").writeText("${cells.first}x${cells.second} ${w}x$h\n") }
    }

    private fun assignments(screen: String) = SCREEN_STATE.findAll(screen).map { it.groupValues[1] to it.groupValues[2].trim() }.toList()

    private fun isLive(spec: WidgetSpec): Boolean {
        if (spec.file.name in previewing) return true
        if ((shownApps[spec.file.name] ?: 0) > 0) return true
        if (!visible) return false
        if (spec.kind == OwlKind.Strip) return LauncherStyle.recentApps && stripSpec()?.file?.name == spec.file.name
        if (spec.file.name == openScreen) return true
        if (spec.kind == OwlKind.Panel) return spec.file.name in shownPanels || spec.file.name in gesturePanels()
        if (!onHome(spec)) return false
        val pages = pages
        val here = pages.indexOf(activePage)
        val there = pages.indexOf(spec.page)
        return here < 0 || there < 0 || kotlin.math.abs(here - there) <= 1
    }

    private fun compile(
        file: File,
        previous: WidgetSpec?,
    ): WidgetSpec {
        val stamp = file.lastModified()
        val bytes = runCatching { file.readBytes() }.getOrElse { return broken(file, previous, stamp, it.message ?: "can't read", "") }
        val text = String(bytes)
        val hash = sha256Hex(bytes)
        hashes[file.name] = hash
        return try {
            val p = Compiler.compile(text)
            writeError(file, null)
            for (w in p.warnings + limits.warnings(p)) writeError(file, "warning: $w", append = true)
            writeCheck(file, hash, "ok")
            WidgetSpec(file, p.name, layout.pageOn(file.name, p.page), p.order, p, null, p.size, p.minSize, stamp, p.kind)
        } catch (e: CompileError) {
            broken(file, previous, stamp, Source(text).format(e), hash, OwlKind.of(text))
        } catch (e: RuntimeException) {
            broken(file, previous, stamp, e.toString(), hash, OwlKind.of(text))
        }
    }

    private fun broken(
        file: File,
        previous: WidgetSpec?,
        stamp: Long,
        error: String,
        hash: String,
        kind: OwlKind = previous?.kind ?: OwlKind.Widget,
    ): WidgetSpec {
        writeError(file, error)
        writeCheck(file, hash, "error")
        return WidgetSpec(file, file.nameWithoutExtension, previous?.page ?: layout.pageOn(file.name, if (kind == OwlKind.Face) FACE_PAGE else 1), previous?.order ?: 999, null, error, previous?.size, previous?.minSize ?: (1 to 1), stamp, kind)
    }
    private val errorWriter = Dispatchers.IO.limitedParallelism(1)

    private fun writeError(
        file: File,
        error: String?,
        append: Boolean = false,
    ) {
        val target = File(errorDir, file.name + ".txt")
        scope.launch(errorWriter) {
            runCatching {
                when {
                    error == null -> target.delete()
                    append -> {
                        errorDir.mkdirs()
                        if (target.length() < 64 shl 10) target.appendText("runtime: $error\n")
                    }
                    else -> {
                        errorDir.mkdirs()
                        target.writeText(error + "\n")
                    }
                }
            }
        }
    }

    private fun retractError(
        file: File,
        error: String,
    ) {
        val target = File(errorDir, file.name + ".txt")
        scope.launch(errorWriter) {
            runCatching {
                if (!target.exists()) return@runCatching
                val lines = target.readLines()
                val kept = lines - "runtime: $error"
                when {
                    kept.size == lines.size -> Unit
                    kept.isEmpty() -> target.delete()
                    else -> target.writeText(kept.joinToString("\n", postfix = "\n"))
                }
            }
        }
    }
    private fun writeCheck(
        file: File,
        hash: String,
        result: String,
        preview: String? = null,
    ): Job {
        val text = "sha256 $hash\nresult $result\n" + (preview?.let { "$it\n" } ?: "")
        return scope.launch(errorWriter) {
            runCatching { writeAtomically(File(checkDir, "${file.name}.txt"), text.toByteArray()) }
        }
    }

    fun managed(): List<Managed> {
        fun asset(
            path: String,
            target: File,
            policy: Policy,
        ) = Managed.asset(context, path, target, policy)

        val assets = context.assets
        return buildList {
            add(asset("widgets/README.md", File(dir, "README.md"), Policy.Owned))
            for (name in assets.list("widgets/docs").orEmpty()) add(asset("widgets/docs/$name", File(dir, "docs/$name"), Policy.Owned))
            for (name in assets.list("widgets/examples").orEmpty()) add(asset("widgets/examples/$name", File(dir, "examples/$name"), Policy.Seeded))
            for (name in assets.list("widgets").orEmpty().filter { it.endsWith(".owl") }) add(asset("widgets/$name", File(dir, name), Policy.Seeded))
            add(asset("widgets/$DRAWER", File(dir, STOCK_DRAWER), Policy.Owned))
            add(asset("widgets/$STRIP", File(dir, STOCK_STRIP), Policy.Owned))
        }
    }

    companion object {
        private val SCREEN_STATE = Regex("""(\w+)\s*=\s*("(?:[^"\\]|\\.)*"|[^;]+)""")
        private const val SCREEN_SETTLE_MS = 3_000L
        const val DRAWER = "drawer.owl"

        const val STOCK_DRAWER = ".stock-drawer.owl"
        const val STRIP = "strip.owl"

        const val STOCK_STRIP = ".stock-strip.owl"
        private const val STRIP_HEIGHT = "strip_height_px"
        private const val STRIP_WIDTH = "strip_width_px"
    }
}
