package dev.omalauncher.ui.home

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.omalauncher.ui.EmbeddedBrowser
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.util.Collections
import java.util.WeakHashMap

/** Focus, touch ownership and keyboard avoidance for native widget fields and Browser tiles. */
class HomeInput {
    var lift = 0f
        private set
    var cut by mutableFloatStateOf(0f)
        private set
    var keyboardLeaving by mutableStateOf(false)
    var tile: Rect? = null
    var field by mutableStateOf<TileField?>(null)
        private set
    var browser by mutableStateOf<EmbeddedBrowser?>(null)
        private set
    val typing get() = field != null || browser != null
    private val holds = HomeLock()
    var editing by mutableStateOf(false)
    val locked get() = holds.locked || (browser != null && !editing)

    fun holdWidgets(showing: Set<Any>, holding: Set<Any>) = holds.widgets(showing, holding)

    fun unlock() {
        deactivate()
        holds.unlockAll()
    }

    fun typingIn(instance: WidgetInstance) = instance.owns(browser) || field?.widget === instance

    fun deactivate() {
        tile = null
        field?.release()
        field = null
        releaseBrowser()
    }

    fun focused(f: TileField) {
        tile = null
        releaseBrowser()
        field = f
    }

    fun unfocused(f: TileField) {
        if (field === f) field = null
    }

    fun focused(b: EmbeddedBrowser) {
        tile = null
        field?.release()
        field = null
        browser = b
    }

    fun unfocused(b: EmbeddedBrowser) {
        if (browser === b) browser = null
    }

    private fun releaseBrowser() {
        browser?.clearFocus()
        browser = null
    }

    /** A press outside the lifted tile returns touches and keyboard focus to home. */
    fun pressAt(p: Offset) {
        val bounds = typingBounds(field != null, tile, browser?.bounds) ?: return
        if (!bounds.translate(0f, -lift).contains(p)) deactivate()
    }

    /** Lift above the keyboard, cutting only the part that cannot fit below the status bar. */
    fun liftFor(
        imeHeight: Int,
        imeTarget: Int,
        windowHeight: Int,
        margin: Float,
        top: Float,
        minHeight: Float,
    ): Float {
        val bounds = typingBounds(field != null, tile, browser?.bounds)
        val (l, c) = bounds?.let { liftAndCut(it, imeHeight, imeTarget, windowHeight, margin, top, minHeight) } ?: (0f to 0f)
        lift = l
        cut = c
        return lift
    }

    companion object {
        internal fun typingBounds(
            fieldFocused: Boolean,
            tile: Rect?,
            surface: Rect?,
        ): Rect? = if (fieldFocused) tile else surface?.let { tile ?: it }

        /** The lift and cut for [bounds], see [liftFor]. */
        internal fun liftAndCut(
            bounds: Rect,
            imeHeight: Int,
            imeTarget: Int,
            windowHeight: Int,
            margin: Float,
            top: Float,
            minHeight: Float,
        ): Pair<Float, Float> {
            fun overlap(ime: Int) = if (ime == 0) 0f else (bounds.bottom + margin - (windowHeight - ime)).coerceAtLeast(0f)
            val room = (bounds.top - top).coerceAtLeast(0f)
            return minOf(overlap(imeHeight), room) to (overlap(imeTarget) - room).coerceIn(0f, (bounds.height - minHeight).coerceAtLeast(0f))
        }
    }
}

/**
 * The widgets holding the home screen still, from their `lock:`. A set, since two can hold it at once and one letting go
 * must not free the screen the other holds. Never saved, so a restart comes up unlocked. Main thread only.
 */
internal class HomeLock {
    // mutableStateSetOf doesn't exist; a map with unit values is the same thing, and recomposes what reads it.
    private val widgets = mutableStateMapOf<Any, Unit>()

    /**
     * Widgets whose hold Back or the cue let go of. Their `lock:` still says true, but the person said otherwise: they
     * stay let go until it's seen false, so the next game, not this one, holds the screen again. A page turned away from
     * and back doesn't count as false. Weak, so a widget removed while let go isn't kept for it.
     */
    private val released: MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())

    /** Something holds the home screen still. */
    val locked get() = widgets.isNotEmpty()

    /**
     * The widgets [showing], and those of them whose `lock:` [holding] now, in place of the ones before: a widget whose
     * lock turned false, or that went out of sight (its page turned away, it was removed or reloaded), lets go.
     */
    fun widgets(
        showing: Set<Any>,
        holding: Set<Any>,
    ) {
        released.removeAll { it in showing && it !in holding }
        val now = holding - released
        widgets.keys.retainAll(now)
        now.forEach { widgets[it] = Unit }
    }

    /** Back or the cue's button: everything lets go, and the widgets' locks stay let go until they turn false. */
    fun unlockAll() {
        released.addAll(widgets.keys)
        widgets.clear()
    }
}

/** A text field on a home tile's widget, which has the keyboard while it's [HomeInput.field]; [release] takes its focus away. */
class TileField(
    /** Its widget's instance, to tell which tile lifts. */
    val widget: Any,
    val release: () -> Unit,
)
