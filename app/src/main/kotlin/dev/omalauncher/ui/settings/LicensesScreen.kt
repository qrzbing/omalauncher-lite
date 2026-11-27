package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.BuildConfig
import dev.omalauncher.R
import dev.omalauncher.system.assetText
import dev.omalauncher.system.openUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.keyScrolled

/**
 * What the app ships that others wrote. [license] names a text in assets/licenses; [notice] is
 * the component's copyright line, which goes next to the license.
 */
private class Component(
    val name: String,
    @StringRes val use: Int,
    val license: String,
    val notice: String,
    val url: String,
)

private const val APACHE = "apache-2.0"

private val COMPONENTS =
    listOf(
        Component(
            "Omarchy",
            R.string.licenses_use_omarchy,
            "mit",
            "Copyright (c) David Heinemeier Hansson",
            "https://github.com/omacom/omarchy",
        ),
        Component("Nerd Fonts", R.string.licenses_use_nerd_fonts, "mit", "Copyright (c) 2014 Ryan L McIntyre", "https://www.nerdfonts.com"),
        Component(
            "Weather Icons",
            R.string.licenses_use_weather_icons,
            "ofl-1.1",
            "Copyright (c) Erik Flowers. Licensed under the SIL Open Font License 1.1.",
            "https://erikflowers.github.io/weather-icons/",
        ),
        Component(
            "Material Design Icons",
            R.string.licenses_use_mdi,
            APACHE,
            "Copyright (c) Pictogrammers",
            "https://pictogrammers.com/library/mdi/",
        ),
        Component(
            "Compose Multiplatform",
            R.string.licenses_use_compose,
            APACHE,
            "Copyright 2020-2026 JetBrains s.r.o. and respective authors and developers",
            "https://github.com/JetBrains/compose-multiplatform",
        ),
        Component(
            "Android Jetpack",
            R.string.licenses_use_jetpack,
            APACHE,
            "Copyright The Android Open Source Project",
            "https://developer.android.com/jetpack/androidx",
        ),
        Component(
            "Kotlin and kotlinx.coroutines",
            R.string.licenses_use_kotlin,
            APACHE,
            "Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors",
            "https://kotlinlang.org",
        ),
        Component(
            "Apache Commons Compress",
            R.string.licenses_use_commons_compress,
            APACHE,
            "Apache Commons Compress\nCopyright 2002-2026 The Apache Software Foundation\n\n" +
                "This product includes software developed at The Apache Software Foundation (https://www.apache.org/).",
            "https://commons.apache.org/proper/commons-compress/",
        ),
        Component("AndroidSVG", R.string.licenses_use_androidsvg, APACHE, "Copyright 2013 Paul LeBeau, Cave Rock Software Ltd.", "https://bigbadaboom.github.io/androidsvg/"),
        Component("ZXing", R.string.licenses_use_zxing, APACHE, "Copyright 2007-2025 ZXing authors", "https://github.com/zxing/zxing"),
        Component("JSON-java", R.string.licenses_use_json, "public-domain", "Public Domain.", "https://github.com/stleary/JSON-java"),
    )

/** Third-party notices, opened from settings. Tapping an entry shows its full license text. */
@Composable
fun LicensesScreen(onDismiss: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    OverlayPanel(stringResource(R.string.licenses_title), onDismiss, contentWidth = ReadingWidth) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                BasicText(
                    stringResource(R.string.licenses_header, BuildConfig.VERSION_NAME),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            items(COMPONENTS, key = { it.name }) { c ->
                val expanded = open == c.name
                // Only its header opens and closes it: keys go from there into what it shows, which a tap target around
                // it all would keep them out of.
                Column(Modifier.card()) {
                    Row(Modifier.clickable { open = if (expanded) null else c.name }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            BasicText(c.name, style = Mono.copy(fontSize = TextSize.Item))
                            BasicText("${c.license} · ${stringResource(c.use)}", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                        }
                        Symbol(if (expanded) Glyph.ChevronDown else Glyph.ChevronRight, Palette.accent, fontSize = TextSize.Title)
                    }
                    if (expanded) Details(c)
                }
            }
        }
    }
}

@Composable
private fun Details(c: Component) {
    val context = LocalContext.current
    val text by produceState<String?>(null, c.license) {
        value =
            if (c.license == "public-domain") {
                null
            } else {
                withContext(Dispatchers.IO) { context.assetText("licenses/${c.license}.txt") }
            }
    }
    val small = Mono.copy(fontSize = TextSize.Small)
    val open = remember(context) { { url: String -> context.openUrl(url); Unit } }
    Spacer(Modifier.height(10.dp))
    BasicText(c.notice, style = small)
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BracketAction(stringResource(R.string.licenses_website), Palette.accent) { open(c.url) }
    }
    text?.let {
        Spacer(Modifier.height(10.dp))
        BasicText(it, Modifier.keyScrolled(around = true), style = small.copy(color = Palette.muted))
    }

}
