package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import android.app.WallpaperManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import dev.omalauncher.widgets.FACE_PAGE
import dev.omalauncher.widgets.isFacePage
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBars
import dev.omalauncher.theme.Style
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.system.ScreenLock
import dev.omalauncher.Runtime
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import dev.omalauncher.widgets.render.LocalHomeTiles
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.MenuItems
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.keyActivated

@Composable
fun HomeScreen(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
) {
    val engine = runtime.widgets
    val arrange = remember { Arrange() }
    val screen =
        when {
            coverScreen() -> Screen.COVER
            unfoldedScreen() -> Screen.UNFOLDED
            else -> Screen.MAIN
        }
    val scrolling = LauncherStyle.style[Style.VERTICAL_SCROLL]
    SideEffect { engine.show(screen, scrolling) }
    val scrolls = remember { HashMap<Pair<Screen, Int>, ScrollState>() }
    // A gesture can outlive the frame that chose the screen, so read the layout's current one.
    fun scrollFor(page: Int) = scrolls.getOrPut(engine.layout.screen to page) { ScrollState(0) }
    var scrollHomeRequest by remember { mutableIntStateOf(0) }
    val per = if (showsTwoPages(windowSize())) 2 else 1
    val pageNumbers =
        pagerPages(
            engine.pages,
            lastEmpty = engine.itemsOn(engine.pages.last()).isEmpty(),
            emptyPageLeft = LauncherStyle.emptyPageLeft,
            emptyPageRight = LauncherStyle.emptyPageRight || arrange.carry != null,
        )
    fun faceOn(page: Int?) = page?.let { engine.layout.owner(engine.itemsOn(it)) as? WidgetItem }?.takeIf { it.isFace }
    fun full(page: Int?) = page != null && (isFacePage(page) || faceOn(page) != null)
    val slots = if (engine.loaded) slotsOf(pageNumbers, per, ::full) else emptyList()
    fun slotOf(page: Int) = slots.indexOfFirst { page in it }
    fun homePage() = homePageIn(engine.pages, LauncherStyle.homePage)
    val pager = key(engine.loaded) { rememberPagerState(initialPage = slotOf(homePage()).coerceAtLeast(0)) { slots.size } }
    var showPage by remember { mutableStateOf<Int?>(null) }
    val currentSlots by rememberUpdatedState(slots)
    LaunchedEffect(showPage) {
        val page = showPage ?: return@LaunchedEffect
        try {
            withTimeoutOrNull(2_000) { snapshotFlow { currentSlots.indexOfFirst { page in it } }.first { it >= 0 } }?.let { pager.scrollToPage(it) }
        } finally {
            if (showPage == page) showPage = null
        }
    }

    val input = runtime.input
    val editing = state.editing != null || arrange.folder != null
    SideEffect { input.editing = editing }
    BackHandler(enabled = input.locked) { input.unlock() }
    BackHandler(enabled = input.typing) { input.deactivate() }
    val page = input.browser
    BackHandler(enabled = page != null && page.canGoBack) { page?.back() }
    BackHandler(enabled = state.tileSettings != null) { state.tileSettings = null }
    BackHandler(enabled = state.homeMenuOpen) { state.homeMenuOpen = false }
    BackHandler(enabled = arrange.folder != null && !state.homeMenuOpen) { arrange.folder = null }
    BackHandler(enabled = state.editing != null && !state.homeMenuOpen) { state.editing = null }
    LaunchedEffect(arrange.folder) {
        if (arrange.folder == null && engine.shortcuts.items.any { it.key == state.editing && it.folder != null }) state.editing = null
    }
    LaunchedEffect(engine) {
        engine.launcherAction = { action ->
            when (action) {
                "style", "themes" -> state.show(SettingsPage.Style)
                "store" -> state.show(SettingsPage.Store)
                "store:apps" -> state.show(SettingsPage.AppStore)
                "store:faces" -> state.show(SettingsPage.FaceStore)
                "drawer" -> state.open()
                "settings" -> state.show()
                "lock" -> if (runtime.gestures.canLock && !ScreenLock.lock()) state.show(SettingsPage.Permissions)
                else ->
                    action.removePrefix("page:").takeIf { it != action }?.toIntOrNull()?.let {
                        state.close()
                        state.closePull()
                        state.closeScreens()
                        engine.openScreen = null
                        state.requestedPage = it
                    }
            }
        }
    }
    var shownPer by remember { mutableIntStateOf(per) }
    LaunchedEffect(per) {
        if (per == shownPer) return@LaunchedEffect
        val i = slotOf(engine.activePage)
        shownPer = per
        if (i >= 0) pager.scrollToPage(i)
    }
    val lastPage = remember { HashMap<Pair<Screen, Boolean>, Int>() }
    var shownScreen by remember { mutableStateOf(screen) }
    var shownMode by remember { mutableStateOf(scrolling) }
    LaunchedEffect(screen, scrolling) {
        if (screen == shownScreen && scrolling == shownMode) return@LaunchedEffect
        shownScreen = screen
        shownMode = scrolling
        state.editing = null
        arrange.folder = null
        arrange.drop()
        showPage = lastPage[screen to scrolling] ?: homePage()
    }
    val listed = remember { arrayOf(slots) }
    LaunchedEffect(pager.currentPage, slots, engine.loaded) {
        if (!engine.loaded) return@LaunchedEffect
        if (slots != listed[0]) {
            if (listed[0].isEmpty()) engine.activePage = slots.getOrNull(pager.currentPage)?.first() ?: 1
            listed[0] = slots
            val i = slotOf(engine.activePage)
            if (showPage == null && i >= 0 && i != pager.currentPage) {
                pager.scrollToPage(i)
                return@LaunchedEffect
            }
        }
        engine.activePage = slots.getOrNull(pager.currentPage)?.first() ?: 1
        if (engine.layout.screen == shownScreen && showPage == null) lastPage[shownScreen to shownMode] = engine.activePage
        state.currentPage = engine.activePage.takeIf { it >= 1 && !full(it) } ?: 1
    }
    val shown = slots.getOrElse(pager.currentPage) { listOf(1) }
    val faceTyping = shown.mapNotNull(::faceOn).any { f -> engine.instance(f.spec)?.let(input::typingIn) == true }
    val faceShowing = shown.all(::full)
    val statusBarAway = shown.all { faceOn(it)?.let { f -> engine.instance(f.spec) }?.showsStatusBar() == false }
    LaunchedEffect(engine, shown) {
        snapshotFlow {
            val showing = shown.flatMap(engine::itemsOn).filterIsInstance<WidgetItem>().mapNotNullTo(HashSet()) { engine.instance(it.spec) }
            showing to showing.filterTo(HashSet()) { it.holdsHome() }
        }.collect { (showing, holding) -> input.holdWidgets(showing, holding) }
    }
    val fullSlots = slots.map { it.all(::full) }
    SideEffect {
        state.faceShowing = faceShowing
        state.statusBarAway = statusBarAway
        state.barShift = { barShift(fullSlots, pager.currentPage + pager.currentPageOffsetFraction) }
    }
    val view = LocalView.current
    DisposableEffect(engine, view) {
        engine.view = view
        onDispose { if (engine.view === view) engine.view = null }
    }
    LaunchedEffect(pager, view) {
        val wallpapers = WallpaperManager.getInstance(view.context)
        snapshotFlow {
            val last = pager.pageCount - 1
            val offset = if (last <= 0 || !LauncherStyle.parallax) 0.5f else ((pager.currentPage + pager.currentPageOffsetFraction) / last).coerceIn(0f, 1f)
            offset to runtime.themes.liveWallpaperActive
        }.collect { (offset, live) ->
            state.wallpaperOffset = offset
            if (live) {
                view.windowToken?.let {
                    wallpapers.setWallpaperOffsetSteps(if (pager.pageCount > 1) 1f / (pager.pageCount - 1) else 1f, 1f)
                    wallpapers.setWallpaperOffsets(it, offset, 0.5f)
                }
            }
        }
    }
    LaunchedEffect(pager.currentPage) { input.deactivate() }
    DisposableEffect(state) {
        state.onHomeAgain = {
            if (arrange.folder != null) arrange.folder = null else {
                state.requestedPage = homePage()
                scrollHomeRequest++
            }
        }
        onDispose { state.onHomeAgain = {} }
    }
    LaunchedEffect(scrollHomeRequest) {
        if (scrollHomeRequest > 0 && scrolling) scrollFor(homePage()).scrollTo(0)
    }
    LaunchedEffect(state.requestedPage) {
        state.requestedPage?.let { slotOf(it).takeIf { i -> i >= 0 }?.let { i -> pager.animateScrollToPage(i) } }
        state.requestedPage = null
    }

    fun remove(item: HomeItem) {
        state.editing = null
        when (item) {
            is WidgetItem -> engine.removeWidget(item.spec)
            is Shortcut -> {
                engine.shortcuts.remove(item.key)
                runtime.liveTiles.remove(item.key)
            }
            is Folder -> engine.shortcuts.remove(item.key)
        }
        engine.layout.remove(item.key)
    }

    fun edit(spec: WidgetSpec) {
        state.editing = null
        runtime.edit(spec.file.absolutePath)
    }

    val density = LocalDensity.current
    val ime = WindowInsets.ime
    @OptIn(ExperimentalLayoutApi::class)
    val imeTarget = WindowInsets.imeAnimationTarget
    val statusBar = WindowInsets.statusBars.union(WindowInsets.displayCutout)
    LaunchedEffect(input) {
        snapshotFlow { ime.getBottom(density) > 0 }.collect { shown ->
            if (!shown && input.field != null) input.deactivate()
        }
    }
    LaunchedEffect(input) {
        snapshotFlow { imeTarget.getBottom(density) == 0 && input.field != null }
            .collect { input.keyboardLeaving = it }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val showPrompt = LauncherStyle.promptBar
    val showRecent = LauncherStyle.recentApps
    val side = homeSide()?.takeIf { showPrompt || showRecent }
    val focusManager = LocalFocusManager.current
    val turned = homeTurned() && !scrolling
    val sideRoom = sideWidth(runtime)
    val barRoom = if (showPrompt) with(density) { state.barHeight.takeIf { it > 0 }?.toDp() ?: (PromptBarHeight + HomeGap + EdgeGap) } else 0.dp
    Box(
        modifier
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(input) {
                awaitEachGesture { input.pressAt(origin + awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position) }
            },
    ) {
    CompositionLocalProvider(LocalHomeTiles provides input) {
    Column(
        Modifier
            .fillMaxSize()
            .homeTopShadeSwipe(
                runtime,
                state,
                enabled = !input.typing && state.editing == null && arrange.folder == null && !arrange.holding && !input.locked && state.drawer.value <= 0.01f && state.pulled == null,
            )
            .homeSwipe(runtime, state, enabled = (!scrolling || faceShowing) && !input.typing && state.editing == null && arrange.folder == null && !input.locked)
            .graphicsLayer {
                translationY =
                    -input.liftFor(
                        imeHeight = ime.getBottom(density),
                        imeTarget = imeTarget.getBottom(density),
                        windowHeight = view.height,
                        margin = 8.dp.toPx(),
                        top = statusBar.getTop(density) + EdgeGap.toPx(),
                        minHeight = 64.dp.toPx(),
                    )
            }
            .drawWithContent {
                val keyboard = if (!input.typing || faceTyping) 0 else ime.getBottom(density)
                if (keyboard == 0) {
                    drawContent()
                } else {
                    val lift = input.lift - origin.y
                    clipRect(
                        top = statusBar.getTop(density) + lift,
                        bottom = view.height - keyboard - 8.dp.toPx() + lift,
                    ) { this@drawWithContent.drawContent() }
                }
            }
    ) {
        @OptIn(ExperimentalLayoutApi::class)
        val bars = (if (LauncherStyle.style[Style.STATUS_BAR_SHOWN]) WindowInsets.systemBarsIgnoringVisibility else WindowInsets.systemBars).union(WindowInsets.displayCutout)
        val direction = LocalLayoutDirection.current
        val keepClear =
            with(density) {
                GridPad(
                    left = bars.getLeft(density, direction) + if (side == HomeSide.Left) sideRoom.roundToPx() else 0,
                    top = bars.getTop(density),
                    right = bars.getRight(density, direction) + if (side == HomeSide.Right) sideRoom.roundToPx() else 0,
                    bottom = bars.getBottom(density),
                )
            }
        LeftToRight {
        HomeGrid(
            pager = pager,
            keepClear = keepClear,
            slots = slots,
            full = ::full,
            itemsOn = engine::itemsOn,
            layout = engine.layout,
            scrollFor = ::scrollFor,
            arrange = arrange,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) state.stripEntry.requestFocus() } }
                    .then(
                        if (side == null) {
                            Modifier
                        } else {
                            Modifier.onKeyEvent { e ->
                                val direction =
                                    when (e.key) {
                                        Key.DirectionDown -> FocusDirection.Down
                                        Key.DirectionLeft -> FocusDirection.Left.takeIf { side == HomeSide.Left }
                                        Key.DirectionRight -> FocusDirection.Right.takeIf { side == HomeSide.Right }
                                        else -> null
                                    } ?: return@onKeyEvent false
                                e.type == KeyEventType.KeyDown && (focusManager.moveFocus(direction) || state.stripEntry.requestFocus())
                            }
                        },
                    )
                    .focusRequester(state.homeEntry)
                    .focusGroup(),
            selected = state.editing,
            locked = input.locked,
            onSelect = { state.editing = it },
            actions = { item ->
                val app = (item as? Shortcut)?.component?.let { runtime.androidApps.pinned(it, item.profile) }
                val (menu, offered) =
                    offeredShortcuts(item.key) {
                        app?.let { shortcutMenu(runtime, it, page = { item.page }, onOpen = { arrange.folder = null }) }
                    }
                if (offered != null) LauncherDirection { Column {
                    if (menu != null && offered.isNotEmpty()) {
                        MenuItems(emptyList(), { state.editing = null }, minWidth = 160.dp, itemPadding = 12.dp) {
                            ShortcutRows(offered, menu, { state.editing = null }, TextSize.Item, rule = false)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    EditBar {
                        val spec = if (item is WidgetItem) item.spec else (item as? Shortcut)?.owl?.let(engine.specs::app)
                        if (item is WidgetItem && item.spec.program?.screen != null) {
                            EditAction(stringResource(R.string.home_settings)) {
                                state.editing = null
                                engine.openScreen = item.spec.file.name
                            }
                        }
                        if (item is Shortcut && item.owl == null) {
                            runtime.androidKeyOf(item)?.let { appKey ->
                                EditAction(stringResource(R.string.home_settings)) {
                                    state.editing = null
                                    state.tileSettings = AppEditTarget(appKey = appKey, shortcut = item, isApp = item.component != null)
                                }
                            }
                        }
                        if (spec != null) EditAction(stringResource(R.string.home_edit)) { edit(spec) }
                        if (spec != null) {
                            EditAction(stringResource(R.string.home_share)) {
                                state.editing = null
                                state.sharing = spec
                            }
                        }
                        EditAction(stringResource(R.string.home_remove), Palette.red) { remove(item) }
                    }
                } }
            },
            render = { item, placed, selected -> HomeTile(item, placed, selected, runtime, state, arrange, turned) },
            barRoom = if (side == null) barRoom else 0.dp,
            room = if (showRecent && side == null) stripRoom(runtime, vertical = false) else 0.dp,
            turned = turned,
            side = side,
            per = per,
            onLongPressEmpty = { state.homeMenuOpen = true },
            onDoubleTap = runtime.doubleTapAction(state) { state.show(SettingsPage.Gestures) },
            feed = {
                LauncherDirection {
                    PageInvite(stringResource(R.string.home_face_invite_title)) { state.show(SettingsPage.FaceStore) }
                }
            },
            invite = {
                LauncherDirection {
                    PageInvite(stringResource(R.string.home_widget_invite_title)) { state.show(SettingsPage.Store) }
                }
            },
            onNoRoom = { item ->
                val turn = engine.placedOnPhone(item)
                val page = engine.moveToFreePage(item)
                if (turn) showPage = page
            },
            onMove = { item, page ->
                engine.moveToPage(item, page)
                showPage = page
            },
            onGroup = { app, target -> engine.shortcuts.group(app, target) },
            onReorder = { app, before -> engine.shortcuts.moveBefore(app.key, before) },
            onRenameFolder = { folder, name -> engine.shortcuts.rename(folder.key, name) },
        )
        }
    }
    }
    if (input.locked) {
        LockCue(
            face = faceShowing,
            onUnlock = input::unlock,
        )
    }

    }
}

@Composable
private fun PageInvite(
    title: String,
    onBrowse: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 360.dp)
                .frame(1.dp, Palette.border, Palette.background.copy(alpha = 0.85f))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(title, style = Mono.copy(color = Palette.accent))
            Column(Modifier.offset(x = (-8).dp)) {
                BracketAction(stringResource(R.string.home_browse_store), Palette.accent, onClick = onBrowse)
            }
        }
    }
}
internal fun pagerPages(
    pages: List<Int>,
    lastEmpty: Boolean,
    emptyPageLeft: Boolean,
    emptyPageRight: Boolean,
): List<Int> {
    val withFace = if (emptyPageLeft) listOf(minOf(pages.first(), FACE_PAGE + 1) - 1) + pages else pages
    return if (!emptyPageRight || lastEmpty) withFace else withFace + (withFace.last() + 1)
}

internal fun homePageIn(
    pages: List<Int>,
    wanted: Int,
): Int = pages.firstOrNull { it >= wanted } ?: pages.last()

internal fun slotsOf(
    pages: List<Int>,
    per: Int,
    full: (Int) -> Boolean,
): List<List<Int>> {
    if (per == 1) return pages.map { listOf(it) }
    val slots = ArrayList<List<Int>>()
    var i = 0
    while (i < pages.size) {
        val page = pages[i]
        val next = pages.getOrNull(i + 1)
        slots +=
            when {
                full(page) -> listOf(page)
                next == null -> listOf(page, page + 1)
                full(next) -> listOf(page)
                else -> listOf(page, next).also { i++ }
            }
        i++
    }
    return slots
}

internal fun barShift(
    full: List<Boolean>,
    position: Float,
): Float {
    val left = kotlin.math.floor(position).toInt()
    val f = position - left
    val leftFull = full.getOrElse(left) { false }
    val rightFull = full.getOrElse(left + 1) { leftFull }
    return when {
        !leftFull && !rightFull -> 0f
        !leftFull -> -f
        !rightFull -> 1f - f
        else -> 1f
    }
}

@Composable
private fun HomeTile(
    item: HomeItem,
    placed: Modifier,
    selected: Boolean,
    runtime: Runtime,
    state: LauncherState,
    arrange: Arrange,
    turned: Boolean,
) {
    val engine = runtime.widgets
    val input = runtime.input
    val density = LocalDensity.current
    val open: () -> Unit =
        when (item) {
            is WidgetItem -> { -> engine.tap(item.spec) }
            is Shortcut -> { ->
                arrange.folder = null
                runtime.open(item)
            }
            is Folder -> { -> arrange.folder = item.key }
        }
    var keyed by remember(item.key) { mutableStateOf(false) }
    val inside = remember(item.key) { FocusRequester() }
    val keyOpen: () -> Unit = if (item is WidgetItem && item.spec.program?.onTap == null) { { inside.requestFocus() } } else open
    val tile = placed.passesKeys(state.homeEntry).keyActivated(keyOpen, { state.editing = item.key }, inside) { keyed = it.hasFocus }
    val highlighted = selected || keyed
    when (item) {
        is WidgetItem -> {
            val instance = engine.instance(item.spec)
            val typing = instance != null && input.typingIn(instance)
            WidgetTile(
                spec = item.spec,
                instance = engine.instance(item.spec),
                cells = (if (item.isFace) engine.layout.grid else engine.layout.cell(item.key)?.let { it.w to it.h })?.let { (w, h) -> if (turned) h to w else w to h },
                focused = highlighted || (typing && !item.isFace),
                keyboard = if (typing && item.isFace) input.cut else 0f,
                modifier =
                    if (typing && item.isFace) {
                        tile.onGloballyPositioned { input.tile = it.boundsInWindow().translate(0f, input.lift) }
                    } else if (typing) {
                        tile
                            .onGloballyPositioned { input.tile = it.boundsInWindow().translate(0f, input.lift) }
                            .padding(bottom = with(density) { input.cut.toDp() })
                    } else {
                        tile
                    },
                onTap = open,
            )
        }
        is Shortcut -> {
            if (item.size != (1 to 1)) SideEffect { runtime.enlargeShortcutIcon(item) }
            ShortcutTile(
                shortcut = item,
                label = runtime.shortcutLabel(item),
                icon = runtime.shortcutIcon(item, LauncherStyle.monochromeIcons),
                focused = highlighted,
                modifier = tile,
                onTap = open,
                paused = runtime.androidApps.paused(item.profile),
                clone = runtime.androidApps.cloned(item.profile),
                dot = runtime.hasDot(item),
                feed = runtime.liveTileFeed(item),
                livePrefs = runtime.liveTiles[item.key],
                onOpenNotification = { key -> runtime.openLiveNotification(item, key) },
            )
        }
        is Folder ->
            FolderTile(
                folder = item,
                icons = item.apps.take(4).map { runtime.shortcutIcon(it, LauncherStyle.monochromeIcons) },
                labels = item.apps.take(4).map { runtime.shortcutLabel(it) },
                focused = highlighted,
                modifier = tile,
                onTap = open,
                dot = item.apps.any(runtime::hasDot),
            )
    }
}
