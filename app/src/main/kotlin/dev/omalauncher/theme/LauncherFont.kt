package dev.omalauncher.theme

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import androidx.compose.ui.text.font.FontFamily
import dev.omalauncher.R
import dev.omalauncher.ui.LauncherStyle

/** Android's font families with the bundled symbol fonts as fallbacks. */
class LauncherFont(
    private val style: StyleStore,
    private val resources: Resources,
) {
    private val symbols by lazy {
        listOf(R.font.noto_symbols, R.font.nerd_symbols).map {
            android.graphics.fonts.FontFamily.Builder(Font.Builder(resources, it).build()).build()
        }
    }
    private val loaded = HashMap<String, FontFamily>()

    fun restore() = apply()

    fun apply() {
        LauncherStyle.font = family(style.style[Style.FONT])
    }

    fun family(name: String): FontFamily = loaded.getOrPut(name) {
        val system = if (name == Style.SYSTEM_FONT) "monospace" else name
        val typeface = Typeface.CustomFallbackBuilder(symbols.first())
            .apply { symbols.drop(1).forEach(::addCustomFallback) }
            .setSystemFallback(system)
            .build()
        FontFamily(androidx.compose.ui.text.font.Typeface(typeface))
    }
}
