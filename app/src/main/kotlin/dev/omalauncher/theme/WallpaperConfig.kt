package dev.omalauncher.theme

import androidx.compose.runtime.Immutable

enum class WallpaperStrategy(
    val id: String,
) {
    WeightedRandom("weighted_random"),
    RoundRobin("round_robin"),
    ;

    companion object {
        fun of(value: String?): WallpaperStrategy? = entries.firstOrNull { it.id == value }
    }
}

enum class SystemWallpaperSync(
    val id: String,
) {
    Off("off"),
    Lock("lock"),
    Both("both"),
    ;

    companion object {
        fun of(value: String?): SystemWallpaperSync? = entries.firstOrNull { it.id == value }
    }
}

@Immutable
data class BingSourceConfig(
    val weight: Int = 1,
    val markets: List<String> = DEFAULT_MARKETS,
    val days: Int = 8,
    val catalogTtlHours: Int = 6,
    val baseUrl: String = DEFAULT_BASE_URL,
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://www.bing.com"
        val DEFAULT_MARKETS = listOf("zh-CN", "en-US", "ja-JP", "de-DE", "en-GB")
    }
}

@Immutable
data class ChromeSourceConfig(
    val weight: Int = 2,
    val language: String = "zh-CN",
    val collections: List<String> = DEFAULT_COLLECTIONS,
    val catalogTtlHours: Int = 24,
    val baseUrl: String = DEFAULT_BASE_URL,
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://clients3.google.com"
        val DEFAULT_COLLECTIONS =
            listOf(
                "city_for_NTP",
                "underwater",
                "satellite_for_NTP",
                "landscape_for_NTP",
            )
    }
}

@Immutable
data class EarthViewSourceConfig(
    val weight: Int = 1,
    val catalogTtlHours: Int = 168,
    val baseUrl: String = DEFAULT_BASE_URL,
) {
    companion object {
        const val DEFAULT_BASE_URL = "https://new-images-preview-dot-earth-viewer.appspot.com"
    }
}

@Immutable
data class LocalSourceConfig(
    val weight: Int = 2,
    val folders: List<String> = emptyList(),
)

@Immutable
data class CustomSourceConfig(
    val weight: Int = 1,
    val urls: List<String> = emptyList(),
)

@Immutable
data class ThemeSourceConfig(
    val weight: Int = 1,
)

@Immutable
data class WallpaperConfig(
    val enabled: Boolean = false,
    val intervalMinutes: Int = 60,
    val wifiOnly: Boolean = false,
    val strategy: WallpaperStrategy = WallpaperStrategy.WeightedRandom,
    val systemSync: SystemWallpaperSync = SystemWallpaperSync.Off,
    val sources: List<String> = DEFAULT_SOURCES,
    val cacheMaxImages: Int = 60,
    val historySize: Int = 30,
    val timeoutSeconds: Int = 20,
    val bing: BingSourceConfig = BingSourceConfig(),
    val chrome: ChromeSourceConfig = ChromeSourceConfig(),
    val earthview: EarthViewSourceConfig = EarthViewSourceConfig(),
    val local: LocalSourceConfig = LocalSourceConfig(),
    val custom: CustomSourceConfig = CustomSourceConfig(),
    val theme: ThemeSourceConfig = ThemeSourceConfig(),
) {
    fun weightOf(source: String): Int =
        when (source) {
            SOURCE_BING -> bing.weight
            SOURCE_CHROME -> chrome.weight
            SOURCE_EARTHVIEW -> earthview.weight
            SOURCE_LOCAL -> local.weight
            SOURCE_CUSTOM -> custom.weight
            SOURCE_THEME -> theme.weight
            else -> 1
        }.coerceAtLeast(1)

    fun hasSource(source: String): Boolean = source in sources

    fun toggleSource(source: String): WallpaperConfig {
        val next =
            if (source in sources) {
                sources.filter { it != source }
            } else {
                ALL_SOURCES.filter { it in sources || it == source }
            }
        return copy(sources = next)
    }

    fun isNetworkSource(source: String): Boolean = source in NETWORK_SOURCES

    companion object {
        const val SOURCE_BING = "bing"
        const val SOURCE_CHROME = "chrome"
        const val SOURCE_EARTHVIEW = "earthview"
        const val SOURCE_LOCAL = "local"
        const val SOURCE_CUSTOM = "custom"
        const val SOURCE_THEME = "theme"

        val ALL_SOURCES = listOf(SOURCE_BING, SOURCE_CHROME, SOURCE_EARTHVIEW, SOURCE_LOCAL, SOURCE_CUSTOM, SOURCE_THEME)
        val DEFAULT_SOURCES = listOf(SOURCE_BING, SOURCE_CHROME, SOURCE_EARTHVIEW)
        val NETWORK_SOURCES = setOf(SOURCE_BING, SOURCE_CHROME, SOURCE_EARTHVIEW, SOURCE_CUSTOM)
        val INTERVAL_PRESETS = listOf(30, 60, 360, 1440)
    }
}

@Immutable
data class WallpaperMeta(
    val path: String,
    val source: String,
    val itemKey: String,
    val title: String = "",
    val attribution: String = "",
    val collection: String = "",
    val updatedAt: Long = 0L,
)

object WallpaperFile {
    const val VERSION = 1
    const val FILE = "wallpaper.toml"
    const val ERRORS = "wallpaper-errors.txt"

    const val HEADER =
        "# Automatic wallpaper rotation. Edit here or in Settings > Style > Auto wallpaper.\n" +
            "# Sources: bing, chrome, earthview, local, custom, theme.\n" +
            "# Strategy: weighted_random or round_robin. System sync: off, lock or both.\n\n"

    class Decoded(
        val config: WallpaperConfig,
        val problems: List<String>,
    )

    fun versionOf(table: Map<String, Any>): Int = (table["version"] as? Double)?.toInt() ?: 0

    fun migrate(table: MutableMap<String, Any>) {
        table["version"] = VERSION.toDouble()
    }

    fun decode(
        table: Map<String, Any>,
        fallback: WallpaperConfig = WallpaperConfig(),
    ): Decoded {
        val problems = mutableListOf<String>()

        fun bool(
            key: String,
            default: Boolean,
        ): Boolean =
            when (val raw = table[key]) {
                null -> default
                is Boolean -> raw
                else -> {
                    problems += "$key: takes true or false"
                    default
                }
            }

        fun intIn(
            keys: List<String>,
            range: IntRange,
            default: Int,
        ): Int {
            val found = keys.firstNotNullOfOrNull { k -> table[k]?.let { k to it } } ?: return default
            val v = found.second as? Double
            if (v == null || v != Math.rint(v) || v.toInt() !in range) {
                problems += "${found.first}: takes a whole number from ${range.first} to ${range.last}"
                return default
            }
            return v.toInt()
        }

        fun text(
            keys: List<String>,
            default: String,
        ): String {
            val found = keys.firstNotNullOfOrNull { k -> table[k]?.let { k to it } } ?: return default
            val s = (found.second as? String)?.trim()
            if (s.isNullOrEmpty()) {
                problems += "${found.first}: takes text in quotes"
                return default
            }
            return s
        }

        fun stringList(
            keys: List<String>,
            default: List<String>,
            allowEmpty: Boolean = true,
        ): List<String> {
            val found = keys.firstNotNullOfOrNull { k -> table[k]?.let { k to it } } ?: return default
            val raw = found.second as? List<*>
            if (raw == null || raw.any { it !is String }) {
                problems += "${found.first}: takes a list of strings"
                return default
            }
            val cleaned = raw.map { (it as String).trim() }.filter { it.isNotEmpty() }.distinct()
            if (!allowEmpty && cleaned.isEmpty()) {
                problems += "${found.first}: needs at least one entry"
                return default
            }
            return cleaned
        }

        val strategyRaw = text(listOf("strategy"), fallback.strategy.id)
        val strategy =
            WallpaperStrategy.of(strategyRaw) ?: run {
                problems += "strategy: unknown \"$strategyRaw\" (use weighted_random or round_robin)"
                fallback.strategy
            }

        val syncRaw = text(listOf("system_sync"), fallback.systemSync.id)
        val systemSync =
            SystemWallpaperSync.of(syncRaw) ?: run {
                problems += "system_sync: unknown \"$syncRaw\" (use off, lock or both)"
                fallback.systemSync
            }

        val rawSources = stringList(listOf("sources"), fallback.sources, allowEmpty = true)
        val validSources = mutableListOf<String>()
        for (src in rawSources) {
            if (src in WallpaperConfig.ALL_SOURCES) {
                validSources += src
            } else {
                problems += "sources: unknown source \"$src\""
            }
        }

        val bing =
            BingSourceConfig(
                weight = intIn(listOf("bing.weight", "sources.bing.weight"), 1..100, fallback.bing.weight),
                markets = stringList(listOf("bing.markets", "sources.bing.markets"), fallback.bing.markets, allowEmpty = false),
                days = intIn(listOf("bing.days", "sources.bing.days"), 1..8, fallback.bing.days),
                catalogTtlHours = intIn(listOf("bing.catalog_ttl_hours", "sources.bing.catalog_ttl_hours"), 1..720, fallback.bing.catalogTtlHours),
                baseUrl = text(listOf("bing.base_url", "sources.bing.base_url"), fallback.bing.baseUrl),
            )

        val chrome =
            ChromeSourceConfig(
                weight = intIn(listOf("chrome.weight", "sources.chrome.weight"), 1..100, fallback.chrome.weight),
                language = text(listOf("chrome.language", "sources.chrome.language"), fallback.chrome.language),
                collections = stringList(listOf("chrome.collections", "sources.chrome.collections"), fallback.chrome.collections, allowEmpty = false),
                catalogTtlHours = intIn(listOf("chrome.catalog_ttl_hours", "sources.chrome.catalog_ttl_hours"), 1..720, fallback.chrome.catalogTtlHours),
                baseUrl = text(listOf("chrome.base_url", "sources.chrome.base_url"), fallback.chrome.baseUrl),
            )

        val earthview =
            EarthViewSourceConfig(
                weight = intIn(listOf("earthview.weight", "sources.earthview.weight"), 1..100, fallback.earthview.weight),
                catalogTtlHours = intIn(listOf("earthview.catalog_ttl_hours", "sources.earthview.catalog_ttl_hours"), 1..720, fallback.earthview.catalogTtlHours),
                baseUrl = text(listOf("earthview.base_url", "sources.earthview.base_url"), fallback.earthview.baseUrl),
            )

        val local =
            LocalSourceConfig(
                weight = intIn(listOf("local.weight", "sources.local.weight"), 1..100, fallback.local.weight),
                folders = stringList(listOf("local.folders", "sources.local.folders"), fallback.local.folders, allowEmpty = true),
            )

        val custom =
            CustomSourceConfig(
                weight = intIn(listOf("custom.weight", "sources.custom.weight"), 1..100, fallback.custom.weight),
                urls = stringList(listOf("custom.urls", "sources.custom.urls"), fallback.custom.urls, allowEmpty = true),
            )

        val theme =
            ThemeSourceConfig(
                weight = intIn(listOf("theme.weight", "sources.theme.weight"), 1..100, fallback.theme.weight),
            )

        return Decoded(
            config =
                WallpaperConfig(
                    enabled = bool("enabled", fallback.enabled),
                    intervalMinutes = intIn(listOf("interval_minutes"), 5..10080, fallback.intervalMinutes),
                    wifiOnly = bool("wifi_only", fallback.wifiOnly),
                    strategy = strategy,
                    systemSync = systemSync,
                    sources = validSources,
                    cacheMaxImages = intIn(listOf("cache_max_images"), 5..500, fallback.cacheMaxImages),
                    historySize = intIn(listOf("history_size"), 1..200, fallback.historySize),
                    timeoutSeconds = intIn(listOf("timeout_sec"), 5..120, fallback.timeoutSeconds),
                    bing = bing,
                    chrome = chrome,
                    earthview = earthview,
                    local = local,
                    custom = custom,
                    theme = theme,
                ),
            problems = problems,
        )
    }

    fun encode(
        base: Map<String, Any> = emptyMap(),
        config: WallpaperConfig,
    ): LinkedHashMap<String, Any> {
        val out = LinkedHashMap<String, Any>(base)
        out.keys.removeAll { it.startsWith("sources.") }
        out["version"] = VERSION.toDouble()
        out["enabled"] = config.enabled
        out["interval_minutes"] = config.intervalMinutes.toDouble()
        out["wifi_only"] = config.wifiOnly
        out["strategy"] = config.strategy.id
        out["system_sync"] = config.systemSync.id
        out["sources"] = config.sources
        out["cache_max_images"] = config.cacheMaxImages.toDouble()
        out["history_size"] = config.historySize.toDouble()
        out["timeout_sec"] = config.timeoutSeconds.toDouble()

        out["bing.weight"] = config.bing.weight.toDouble()
        out["bing.markets"] = config.bing.markets
        out["bing.days"] = config.bing.days.toDouble()
        out["bing.catalog_ttl_hours"] = config.bing.catalogTtlHours.toDouble()
        if (config.bing.baseUrl != BingSourceConfig.DEFAULT_BASE_URL) {
            out["bing.base_url"] = config.bing.baseUrl
        } else {
            out.remove("bing.base_url")
        }

        out["chrome.weight"] = config.chrome.weight.toDouble()
        out["chrome.language"] = config.chrome.language
        out["chrome.collections"] = config.chrome.collections
        out["chrome.catalog_ttl_hours"] = config.chrome.catalogTtlHours.toDouble()
        if (config.chrome.baseUrl != ChromeSourceConfig.DEFAULT_BASE_URL) {
            out["chrome.base_url"] = config.chrome.baseUrl
        } else {
            out.remove("chrome.base_url")
        }

        out["earthview.weight"] = config.earthview.weight.toDouble()
        out["earthview.catalog_ttl_hours"] = config.earthview.catalogTtlHours.toDouble()
        if (config.earthview.baseUrl != EarthViewSourceConfig.DEFAULT_BASE_URL) {
            out["earthview.base_url"] = config.earthview.baseUrl
        } else {
            out.remove("earthview.base_url")
        }

        out["local.weight"] = config.local.weight.toDouble()
        out["local.folders"] = config.local.folders

        out["custom.weight"] = config.custom.weight.toDouble()
        out["custom.urls"] = config.custom.urls

        out["theme.weight"] = config.theme.weight.toDouble()
        return out
    }
}
