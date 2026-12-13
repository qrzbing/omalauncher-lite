package dev.omalauncher.apps

import androidx.compose.runtime.mutableStateMapOf
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONObject
import java.io.File

/**
 * Per-app or per-shortcut icon override, applied globally across home, folders, drawer and strips.
 */
sealed interface IconOverride {
    /** Force Android's original icon, bypassing the global icon pack. */
    data object System : IconOverride

    /** Auto-match the app using a specific installed icon pack. */
    data class Pack(
        val packageName: String,
    ) : IconOverride

    /** Use a specific drawable from a specific installed icon pack. */
    data class PackDrawable(
        val packageName: String,
        val drawable: String,
    ) : IconOverride

    /** Use a user-imported image stored in `LauncherData.customIconsDir`. */
    data class ImageFile(
        val fileName: String,
    ) : IconOverride

    fun toJson(): JSONObject =
        when (this) {
            System -> JSONObject().put("kind", KIND_SYSTEM)
            is Pack -> JSONObject().put("kind", KIND_PACK).put("package", packageName)
            is PackDrawable ->
                JSONObject()
                    .put("kind", KIND_PACK_DRAWABLE)
                    .put("package", packageName)
                    .put("drawable", drawable)
            is ImageFile -> JSONObject().put("kind", KIND_IMAGE).put("file", fileName)
        }

    companion object {
        private const val KIND_SYSTEM = "system"
        private const val KIND_PACK = "pack"
        private const val KIND_PACK_DRAWABLE = "pack_drawable"
        private const val KIND_IMAGE = "image"

        fun fromJson(o: JSONObject?): IconOverride? {
            if (o == null) return null
            return when (o.optString("kind")) {
                KIND_SYSTEM -> System
                KIND_PACK -> o.optString("package").takeIf { it.isNotBlank() }?.let(::Pack)
                KIND_PACK_DRAWABLE -> {
                    val pkg = o.optString("package").takeIf { it.isNotBlank() } ?: return null
                    val drawable = o.optString("drawable").takeIf { it.isNotBlank() } ?: return null
                    PackDrawable(pkg, drawable)
                }
                KIND_IMAGE -> {
                    val file = o.optString("file").takeIf { isSafeFileName(it) } ?: return null
                    ImageFile(file)
                }
                else -> null
            }
        }

        internal fun isSafeFileName(name: String): Boolean =
            name.isNotBlank() &&
                name != "." &&
                name != ".." &&
                !name.contains('/') &&
                !name.contains('\\') &&
                File(name).name == name
    }
}

data class AppOverride(
    val label: String? = null,
    val icon: IconOverride? = null,
) {
    val normalizedLabel: String? get() = label?.trim()?.takeIf { it.isNotEmpty() }

    val isEmpty: Boolean get() = normalizedLabel == null && icon == null

    fun normalized(): AppOverride = copy(label = normalizedLabel)

    fun toJson(): JSONObject =
        JSONObject().apply {
            normalizedLabel?.let { put("label", it) }
            icon?.let { put("icon", it.toJson()) }
        }

    companion object {
        fun fromJson(o: JSONObject): AppOverride {
            val label = if (o.has("label") && !o.isNull("label")) o.optString("label").trim().takeIf { it.isNotEmpty() } else null
            val icon = IconOverride.fromJson(o.optJSONObject("icon"))
            return AppOverride(label = label, icon = icon)
        }
    }
}

/**
 * Per-app custom labels and icon overrides, persisted in `home/app-overrides.json` using [Versioned].
 * Keys match [AndroidApp.key] and [AndroidShortcut.key].
 */
class AppOverrides(
    private val file: File,
    val iconsDir: File,
) {
    private val entries = mutableStateMapOf<String, AppOverride>()

    var onChanged: (key: String) -> Unit = {}

    init {
        load()
    }

    operator fun get(key: String): AppOverride? = entries[key]

    fun labelOf(key: String): String? = entries[key]?.normalizedLabel

    fun iconOf(key: String): IconOverride? = entries[key]?.icon

    fun iconFile(override: IconOverride.ImageFile): File? {
        if (!IconOverride.isSafeFileName(override.fileName)) return null
        return File(iconsDir, override.fileName)
    }

    fun setLabel(
        key: String,
        label: String?,
    ) = update(key) { it.copy(label = label) }

    fun setIcon(
        key: String,
        icon: IconOverride?,
    ) = update(key) { it.copy(icon = icon) }

    fun reset(key: String) = update(key) { AppOverride() }

    fun update(
        key: String,
        transform: (AppOverride) -> AppOverride,
    ) {
        val previous = entries[key]
        val next = transform(previous ?: AppOverride()).normalized()
        if (next == (previous ?: AppOverride())) return
        val oldImage = previous?.icon as? IconOverride.ImageFile
        val newImage = next.icon as? IconOverride.ImageFile
        if (next.isEmpty) entries.remove(key) else entries[key] = next
        save()
        if (oldImage != null && oldImage != newImage && !isImageReferenced(oldImage.fileName)) {
            iconFile(oldImage)?.delete()
        }
        onChanged(key)
    }

    fun allKeys(): Set<String> = entries.keys.toSet()

    private fun isImageReferenced(fileName: String): Boolean =
        entries.values.any { (it.icon as? IconOverride.ImageFile)?.fileName == fileName }

    private fun load() {
        val data = Versioned.readFile(file, VERSION) ?: return
        entries.clear()
        for ((k, v) in data.mapEntries { _, obj -> AppOverride.fromJson(obj) }) {
            if (!v.isEmpty) entries[k] = v
        }
    }

    private fun save() {
        val root = JSONObject()
        for ((k, v) in entries) {
            if (!v.isEmpty) root.put(k, v.toJson())
        }
        Versioned.writeFile(file, VERSION, root)
    }

    companion object {
        const val VERSION = 1
    }
}
