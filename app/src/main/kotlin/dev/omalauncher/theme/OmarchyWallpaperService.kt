package dev.omalauncher.theme

import android.app.WallpaperColors
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.graphics.toColorInt
import dev.omalauncher.ui.decodeForScreen
import dev.omalauncher.ui.wallpaperCrop
import java.util.concurrent.Executors

/**
 * Android 12+ derives the system color scheme (quick settings, notifications,
 * Settings, keyboard, dynamic-color apps) from the colors the wallpaper reports.
 */
class OmarchyWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = OmarchyEngine()

    private inner class OmarchyEngine : Engine() {
        private val main = Handler(Looper.getMainLooper())
        private val decoder = Executors.newSingleThreadExecutor()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val fadePaint = Paint(Paint.FILTER_BITMAP_FLAG)

        private var colors: Map<String, String> = emptyMap()
        private var bitmap: Bitmap? = null
        private var prevBitmap: Bitmap? = null
        private var loadedPath: String? = null
        private var fadeStartMs = 0L

        private var xOffset = 0.5f

        private val onThemeChanged: () -> Unit = { main.post { reload() } }
        private val fadeStep =
            object : Runnable {
                override fun run() {
                    if (prevBitmap == null) return
                    draw()
                    if (prevBitmap != null && isVisible) {
                        main.postDelayed(this, FRAME_MS)
                    }
                }
            }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setOffsetNotificationsEnabled(true)
            ThemeStore.changeListeners.add(onThemeChanged)
            reload()
        }

        override fun onDestroy() {
            ThemeStore.changeListeners.remove(onThemeChanged)
            main.removeCallbacks(fadeStep)
            prevBitmap?.recycle()
            prevBitmap = null
            bitmap?.recycle()
            bitmap = null
            decoder.shutdownNow()
            super.onDestroy()
        }

        override fun onSurfaceChanged(
            holder: SurfaceHolder,
            format: Int,
            width: Int,
            height: Int,
        ) {
            super.onSurfaceChanged(holder, format, width, height)
            draw()
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            if (xOffset == this.xOffset) return
            this.xOffset = xOffset
            if (isVisible) draw()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) {
                draw()
                if (prevBitmap != null) main.post(fadeStep)
            } else {
                main.removeCallbacks(fadeStep)
                finishFade()
            }
        }

        private fun finishFade() {
            prevBitmap?.recycle()
            prevBitmap = null
            fadeStartMs = 0L
        }

        private fun reload() {
            if (decoder.isShutdown) return
            decoder.execute {
                val (themeColors, file) = ThemeStore.savedSelection(this@OmarchyWallpaperService) ?: (emptyMap<String, String>() to null)
                val decoded = if (file?.path != loadedPath) file?.let { decodeForScreen(it, this@OmarchyWallpaperService) } else null
                main.post {
                    val colorsChanged = themeColors != colors
                    colors = themeColors
                    if (file?.path != loadedPath) {
                        loadedPath = file?.path
                        main.removeCallbacks(fadeStep)
                        finishFade()
                        if (isVisible && bitmap != null && decoded != null) {
                            prevBitmap = bitmap
                            bitmap = decoded
                            fadeStartMs = SystemClock.uptimeMillis()
                            main.post(fadeStep)
                        } else {
                            bitmap?.recycle()
                            bitmap = decoded
                        }
                    }
                    draw()
                    if (colorsChanged) notifyColorsChanged()
                }
            }
        }

        private fun draw() {
            val holder = surfaceHolder
            val canvas = runCatching { holder.lockHardwareCanvas() }.getOrNull() ?: return
            try {
                canvas.drawColor(color("background", Color.BLACK))
                val dst = Rect(0, 0, canvas.width, canvas.height)
                val old = prevBitmap
                val current = bitmap
                if (old != null && current != null) {
                    val progress = ((SystemClock.uptimeMillis() - fadeStartMs).toFloat() / FADE_DURATION_MS).coerceIn(0f, 1f)
                    val oldSrc = wallpaperCrop(old.width, old.height, canvas.width, canvas.height, xOffset)
                    canvas.drawBitmap(old, oldSrc, dst, paint)
                    fadePaint.alpha = (progress * 255f).toInt().coerceIn(0, 255)
                    val curSrc = wallpaperCrop(current.width, current.height, canvas.width, canvas.height, xOffset)
                    canvas.drawBitmap(current, curSrc, dst, fadePaint)
                    if (progress >= 1f) finishFade()
                } else if (current != null) {
                    val src = wallpaperCrop(current.width, current.height, canvas.width, canvas.height, xOffset)
                    canvas.drawBitmap(current, src, dst, paint)
                }
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        private fun color(
            key: String,
            fallback: Int,
        ): Int = colors[key]?.let { runCatching { it.toColorInt() }.getOrNull() } ?: fallback

        /** The theme palette, accent first: Android seeds its system colors from the most prominent one. */
        override fun onComputeColors(): WallpaperColors? {
            if (colors.isEmpty()) return null
            val primary = Color.valueOf(color("accent", Color.BLUE))
            val secondary = Color.valueOf(color("magenta", color("accent", Color.BLUE)))
            val tertiary = Color.valueOf(color("background", Color.BLACK))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return WallpaperColors(primary, secondary, tertiary)
            val hints =
                if (colors["mode"] == "light") WallpaperColors.HINT_SUPPORTS_DARK_TEXT else WallpaperColors.HINT_SUPPORTS_DARK_THEME
            return WallpaperColors(primary, secondary, tertiary, hints)
        }
    }

    private companion object {
        const val FADE_DURATION_MS = 450L
        const val FRAME_MS = 16L
    }
}
