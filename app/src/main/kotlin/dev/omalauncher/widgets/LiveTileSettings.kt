package dev.omalauncher.widgets

import androidx.compose.runtime.mutableStateMapOf
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONObject
import java.io.File

/**
 * Per-app-tile Live Tile settings, persisted in `home/live-tiles.json` using [Versioned].
 * Defaults keep every pinned app tile live out of the box with no extra configuration.
 */
data class LiveTilePrefs(
    val enabled: Boolean = true,
    val privacy: Boolean = false,
    val keepRecent: Boolean = false,
) {
    val isDefault get() = enabled && !privacy && !keepRecent

    fun toJson(): JSONObject =
        JSONObject()
            .put("enabled", enabled)
            .put("privacy", privacy)
            .put("keepRecent", keepRecent)

    companion object {
        fun fromJson(o: JSONObject): LiveTilePrefs =
            LiveTilePrefs(
                enabled = o.optBoolean("enabled", true),
                privacy = o.optBoolean("privacy", false),
                keepRecent = o.optBoolean("keepRecent", false),
            )
    }
}

class LiveTileSettings(
    private val file: File,
) {
    private val entries = mutableStateMapOf<String, LiveTilePrefs>()

    init {
        load()
    }

    operator fun get(key: String): LiveTilePrefs = entries[key] ?: LiveTilePrefs()

    fun update(
        key: String,
        transform: (LiveTilePrefs) -> LiveTilePrefs,
    ) {
        val next = transform(get(key))
        if (next.isDefault) entries.remove(key) else entries[key] = next
        save()
    }

    fun remove(key: String) {
        if (entries.remove(key) != null) save()
    }

    private fun load() {
        val data = Versioned.readFile(file, VERSION) ?: return
        entries.clear()
        entries.putAll(data.mapEntries { _, obj -> LiveTilePrefs.fromJson(obj) })
    }

    private fun save() {
        val root = JSONObject()
        for ((k, v) in entries) root.put(k, v.toJson())
        Versioned.writeFile(file, VERSION, root)
    }

    companion object {
        const val VERSION = 1
    }
}
