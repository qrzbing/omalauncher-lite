package dev.omalauncher.widgets.runtime

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.asImageBitmap
import dev.omalauncher.ui.decodeSampled
import dev.omalauncher.widgets.lang.Program
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bounded widget images from embedded assets, Android and HTTPS, decoded off the main thread. */
internal class WidgetImages(
    private val program: Program,
    private val services: Services,
    private val report: (String) -> Unit,
) {
    /** Where decodes run; set when the widget starts. */
    var scope: CoroutineScope? = null

    /** Decoded images by src, filled in off the main thread; see [image]. */
    private val images = mutableStateMapOf<String, WidgetImage?>()


    /** Srcs asked for so far; main thread only. */
    private val requests = HashSet<String>()

    /** When each src was last asked for, in uptime milliseconds: a Canvas asks for its images on every draw. Main thread only. */
    private val used = HashMap<String, Long>()

    /** How many Image nodes on show have each src; main thread only. */
    private val shown = HashMap<String, Int>()

    /** Srcs on show that weren't loaded for want of room: they load once some other image makes way. Main thread only. */
    private val waiting = LinkedHashSet<String>()

    /** Whether the widget was told it shows more images than are kept. */
    private var reportedFull = false

    /** An Image node showing [src] came on screen. */
    fun show(src: String) {
        shown[src] = (shown[src] ?: 0) + 1
    }

    /** An Image node showing [src] left the screen: an image waiting for room may take its place. */
    fun hide(src: String) {
        val n = (shown[src] ?: 1) - 1
        if (n > 0) {
            shown[src] = n
            return
        }
        shown.remove(src)
        waiting.remove(src)
        if (waiting.isEmpty()) return
        scope?.launch {
            delay(UNUSED_MS)
            for (w in waiting.toList()) {
                if (w !in shown || w in requests) {
                    waiting.remove(w)
                } else if (makeRoom(w)) {
                    waiting.remove(w)
                    requests.add(w)
                    load(w)
                }
            }
        }
    }

    /** The image for [src], loaded off the main thread; safe to read while drawing. */
    fun image(src: String): WidgetImage? {
        if (src.isEmpty()) return null
        // The launcher already holds every app's icon, as snapshot state: reading it redraws once it loads.
        if (src.startsWith("app:")) return services.appIcon(src.removePrefix("app:"))?.let { WidgetImage.Raster(it) }
        if (src.startsWith("icon:")) return services.launcherIcon(src.removePrefix("icon:"))?.let { WidgetImage.Raster(it) }
        if (src.startsWith("mask:")) return services.launcherMask(src.removePrefix("mask:"))?.let { WidgetImage.Raster(it) }
        // Album art changes with every track: Android holds the current one. Only its wrapper is
        // kept, so asking again for the same art gives the same image and redraws nothing.
        if (src.startsWith("media:")) {
            val art = services.androidImage(src) ?: return null
            mediaArt?.takeIf { it.first === art }?.let { return it.second }
            return WidgetImage.Raster(art.asImageBitmap()).also { mediaArt = art to it }
        }
        used[src] = android.os.SystemClock.uptimeMillis()
        if (src !in requests) {
            // Not from inside a draw: that would write state while drawing.
            scope?.launch {
                if (src in requests) return@launch
                if (!makeRoom(src)) {
                    if (src in shown) waiting.add(src)
                    return@launch
                }
                requests.add(src)
                load(src)
            }
        }
        return images[src]
    }

    /**
     * Whether [src] may be kept: at most MAX_IMAGES bitmaps and MAX_VECTORS SVGs, which are small whatever size they're
     * drawn at. A src that changes (a cover per track) mustn't keep every image it ever showed, so one that no Image node
     * shows and no Canvas drew for [UNUSED_MS] makes way, the longest unused first. While all are on show, [src] waits:
     * dropping them all, as this did, had 40 images on show load again and again, a core busy for good and none of them
     * showing for long.
     */
    private fun makeRoom(src: String): Boolean {
        val vector = isVector(src)
        val kept = requests.filter { isVector(it) == vector }
        if (kept.size < if (vector) MAX_VECTORS else MAX_IMAGES) return true
        val now = android.os.SystemClock.uptimeMillis()
        // Srcs asked for once and gone again (a value that changes every second) mustn't pile up here.
        if (used.size > 4 * MAX_VECTORS) used.keys.retainAll(requests + shown.keys)
        val unused = kept.filter { it !in shown && now - (used[it] ?: 0L) >= UNUSED_MS }.minByOrNull { used[it] ?: 0L }
        if (unused != null) {
            forget { it == unused }
            return true
        }
        if (!reportedFull) {
            reportedFull = true
            report("more than ${if (vector) MAX_VECTORS else MAX_IMAGES} ${if (vector) "SVGs" else "images"} on show at once: the rest aren't drawn")
        }
        return false
    }

    /** Whether [src] is an SVG: decoded as one, or, until it's loaded, named like one. */
    private fun isVector(src: String) = images[src]?.let { it is WidgetImage.Vector } ?: src.substringBefore('?').endsWith(".svg", ignoreCase = true)

    private fun forget(which: (String) -> Boolean) {
        val gone = requests.filter(which)
        requests.removeAll(gone.toSet())
        for (src in gone) {
            images.remove(src)
            used.remove(src)
        }
    }

    /** The album art last asked for, and its image; main thread only. */
    private var mediaArt: Pair<Bitmap, WidgetImage.Raster>? = null

    /** When failed images were last retried, in elapsed milliseconds. */
    private var checked = 0L

    /** Srcs being loaded now; main thread only. A recheck while one loads skips it rather than decoding it twice. */
    private val loading = HashSet<String>()

    private fun load(src: String) {
        val scope = scope ?: return
        scope.launch {
            if (!loading.add(src)) return@launch
            try {
                loadNow(src)
            } finally {
                loading.remove(src)
            }
        }
    }

    private suspend fun loadNow(src: String) {
        if (src.startsWith("/") || src.startsWith("~/")) {
            report("unsupported in Android-only OWL: guest file")
            return
        }
        val remote = src.startsWith("https://")
        // The cache keeps a downloaded image fresh; one that loaded stays for as long as the widget runs.
        if (remote && images[src] != null) return
        val image = withContext(Dispatchers.IO) { runCatching { decode(src) }.getOrNull() }
        if (image == null) report(if (remote) "image '$src' couldn't be downloaded, or isn't an image" else "image '$src' couldn't be loaded")
        images[src] = image
    }

    /** [src]'s image, from its asset or the web; off the main thread. */
    private suspend fun decode(
        src: String,
    ): WidgetImage? {
        val bytes =
            when {
                src.startsWith("https://") -> if (program.level < 8) return null else services.remoteFile(src)?.readBytes() ?: return null
                else -> program.asset(src.removePrefix("asset:")) ?: return null
            }
        if (isSvg(bytes)) return if (bytes.size <= MAX_SVG_BYTES) decodeSvg(bytes)?.let { WidgetImage.Vector(it) } else null
        // An asset is drawn at full size (minWidth too big to halve); either way, nothing over the cap is decoded at all.
        val minSide = if (src.startsWith("https://")) MAX_IMAGE_SIDE / 2 else Int.MAX_VALUE
        return raster(decodeSampled(bytes, minSide, maxBytes = MAX_IMAGE_BYTES.toLong()))
    }

    // A small PNG can hold a huge flat image; drawing one over Android's limit throws on every frame.
    private fun raster(bitmap: Bitmap?) = bitmap?.takeIf { it.byteCount <= MAX_IMAGE_BYTES }?.let { WidgetImage.Raster(it.asImageBitmap()) }

    /** Retry failed remote images after a source update, at most every few seconds. */
    fun recheck() {
        val now = android.os.SystemClock.elapsedRealtime()
        // A stream can print many lines a second: its images are checked at most once a second.
        val due = now - checked >= RECHECK_MS
        if (due) {
            checked = now
            for (src in requests) if (!src.startsWith("asset:")) load(src)
        }
    }

    private companion object {
        /** How often failed images are retried. */
        private const val RECHECK_MS = 5_000L


        /** Distinct bitmaps kept per widget. */
        private const val MAX_IMAGES = 32

        /** How long an image goes undrawn before a new one may take its place. */
        private const val UNUSED_MS = 2_000L

        /** Distinct SVGs kept per widget; each is drawing commands, a few KB. */
        private const val MAX_VECTORS = 128

        /** SVG files larger than this aren't drawn. */
        private const val MAX_SVG_BYTES = 1 shl 20


        /** Images are decoded no larger than needed for a tile this big, in pixels. */
        private const val MAX_IMAGE_SIDE = 1080

        /** Decoded images larger than this are dropped; Android refuses to draw past 100 MB. */
        private const val MAX_IMAGE_BYTES = 32 shl 20
    }
}
