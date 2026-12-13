package dev.omalauncher.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.drawable.Drawable
import android.util.Log
import androidx.annotation.WorkerThread
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * Most icon packs (Arcticons, Lawnicons) use the ADW/Nova format: appfilter.xml maps an app's launcher activity to one
 * of the pack's drawables, and drawable.xml lists every icon available for manual picking.
 */
class IconPack private constructor(
    val packageName: String,
    private val res: Resources,
    private val names: Map<String, String>,
) {
    private val drawableIds = ConcurrentHashMap<String, Int>()
    private var cachedDrawables: List<String>? = null

    fun drawable(
        component: ComponentName,
        densityDpi: Int,
    ): Drawable? {
        val name = names["${component.packageName}/${component.className}"] ?: names[component.packageName] ?: return null
        return drawableByName(name, densityDpi)
    }

    fun drawableByName(
        name: String,
        densityDpi: Int,
    ): Drawable? {
        if (name.isBlank()) return null
        val id =
            drawableIds.computeIfAbsent(name) {
                @Suppress("DiscouragedApi") // Packs name their drawables in appfilter.xml/drawable.xml; there are no ids to go by.
                res.getIdentifier(it, "drawable", packageName)
            }
        if (id == 0) return null
        return runCatching { res.getDrawableForDensity(id, densityDpi, null) }.getOrNull()
    }

    /**
     * All icon drawable names exposed by this pack (from `drawable.xml` plus any extra ones in `appfilter.xml`).
     * Parsed lazily on a worker thread so opening the app catalog doesn't pay the cost until the picker is used.
     */
    @WorkerThread
    fun allDrawables(): List<String> {
        cachedDrawables?.let { return it }
        val seen = LinkedHashSet<String>()
        try {
            val parser = xmlResourceOrAsset(res, packageName, "drawable")
            if (parser != null) {
                try {
                    readDrawableList(parser, seen)
                } finally {
                    (parser as? XmlResourceParser)?.close()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "cannot read $packageName's drawable.xml", e)
        }
        for (name in names.values) {
            if (name.isNotBlank()) seen.add(name)
        }
        return seen.sorted().also { cachedDrawables = it }
    }

    companion object {
        private const val TAG = "iconpack"

        /** ADW's is the one nearly all packs declare. */
        private val ACTIONS = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME")

        fun installed(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            return ACTIONS
                .flatMap { action -> runCatching { pm.queryIntentActivities(Intent(action), 0) }.getOrDefault(emptyList()) }
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .map { it.packageName to pm.getApplicationLabel(it).toString() }
                .sortedBy { it.second.lowercase() }
        }

        @WorkerThread
        fun load(
            context: Context,
            packageName: String,
        ): IconPack? {
            val res =
                try {
                    context.packageManager.getResourcesForApplication(packageName)
                } catch (_: PackageManager.NameNotFoundException) {
                    return null
                }
            val names = HashMap<String, String>()
            try {
                val parser = xmlResourceOrAsset(res, packageName, "appfilter")
                if (parser != null) {
                    // A compiled one holds the pack's resources until closed.
                    try {
                        readAppfilter(parser, names)
                    } finally {
                        (parser as? XmlResourceParser)?.close()
                    }
                } else if (xmlResourceOrAsset(res, packageName, "drawable") == null) {
                    return null
                }
            } catch (e: Exception) {
                Log.w(TAG, "cannot read $packageName's appfilter.xml", e)
                return null
            }
            return IconPack(packageName, res, names)
        }

        /** A pack's XML file (appfilter.xml or drawable.xml): compiled in res/xml, or as plain text in its assets. */
        private fun xmlResourceOrAsset(
            res: Resources,
            packageName: String,
            name: String,
        ): XmlPullParser? {
            @Suppress("DiscouragedApi")
            val id = res.getIdentifier(name, "xml", packageName)
            if (id != 0) return res.getXml(id)
            val text = runCatching { res.assets.open("$name.xml").use { it.readBytes() } }.getOrNull() ?: return null
            return XmlPullParserFactory.newInstance().newPullParser().apply { setInput(text.inputStream(), null) }
        }

        internal fun readAppfilter(
            parser: XmlPullParser,
            into: MutableMap<String, String>,
        ) {
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
                val (pkg, cls) = appfilterComponent(parser.getAttributeValue(null, "component") ?: continue) ?: continue
                val drawable = parser.getAttributeValue(null, "drawable")?.takeIf { it.isNotBlank() } ?: continue
                into.putIfAbsent("$pkg/$cls", drawable)
                into.putIfAbsent(pkg, drawable)
            }
        }

        internal fun readDrawableList(
            parser: XmlPullParser,
            into: MutableCollection<String>,
        ) {
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
                val drawable = parser.getAttributeValue(null, "drawable")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                into.add(drawable)
            }
        }

        /** Matches drawable names like `wechat_alt` against multi-word queries like `we chat`, preferring prefix matches. */
        fun filterDrawableNames(
            all: List<String>,
            query: String,
        ): List<String> {
            val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return all
            val prefix = ArrayList<String>()
            val rest = ArrayList<String>()
            val first = tokens[0]
            for (name in all) {
                val lower = name.lowercase()
                val spaced = lower.replace('_', ' ')
                if (tokens.all { it in lower || it in spaced }) {
                    if (lower.startsWith(first) || spaced.startsWith(first)) prefix.add(name) else rest.add(name)
                }
            }
            return if (rest.isEmpty()) prefix else prefix + rest
        }

        /** appfilter.xml writes a component as `ComponentInfo{pkg/cls}`; the class may start with a dot. */
        fun appfilterComponent(value: String): Pair<String, String>? {
            val inner = value.trim().removePrefix("ComponentInfo{").removeSuffix("}")
            val pkg = inner.substringBefore('/', "").trim()
            val cls = inner.substringAfter('/', "").trim()
            if (pkg.isEmpty() || cls.isEmpty()) return null
            return pkg to if (cls.startsWith('.')) pkg + cls else cls
        }
    }
}
