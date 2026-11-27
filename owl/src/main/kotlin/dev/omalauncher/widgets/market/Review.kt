package dev.omalauncher.widgets.market

import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.ShaderCost
import dev.omalauncher.widgets.lang.Source

/**
 * The marketplace rules for one submitted widget or app: it compiles, it lives at
 * `widgets/<author>/<name>/widget.owl` (an app at `apps/<author>/<name>/app.owl`),
 * its meta describes it, and anything risky in its commands is pointed out to the reviewer.
 * A face with several pages has its others beside face.owl as `page-2.owl`, `page-3.owl`, …;
 * face.owl's meta describes them all, so theirs isn't checked.
 */
class Review(
    /** Path relative to the marketplace repo root. */
    val path: String,
    val text: String,
    /** The same widget on the main branch, when this is an update. */
    val previous: String? = null,
) {
    val errors = ArrayList<String>()
    val warnings = ArrayList<String>()
    var program: Program? = null
        private set
    var author = ""
        private set
    var name = ""
        private set

    /** Which of its face's pages this is: 1 for face.owl (and every widget and app), 2 for page-2.owl, … */
    var page = 1
        private set

    /** What the path says it is: under apps/ an app, under faces/ a face, else a widget. */
    val kind get() = OwlKind.entries.firstOrNull { path.startsWith(it.word + "s/") } ?: OwlKind.Widget

    val id get() = "$author/$name"
    val version get() = Catalog.metaText(program?.meta?.get("version")).orEmpty()
    val sha256 get() = sha256Hex(text.toByteArray())

    init {
        run()
    }

    private fun run() {
        // Both name the author and the name as groups 2 and 3; a page's number is PAGE's group 4.
        val m = PATH.matchEntire(path) ?: PAGE.matchEntire(path)
        if (m == null) {
            errors += "widgets go at widgets/<author>/<name>/widget.owl, faces at faces/<author>/<name>/face.owl and apps at apps/<author>/<name>/app.owl, " +
                "in lowercase letters, digits and dashes (got $path); a face's other pages go beside it as page-2.owl, page-3.owl, …"
        } else {
            author = m.groupValues[2]
            name = m.groupValues[3]
            page = m.groupValues.getOrNull(4)?.toIntOrNull() ?: 1
        }
        val size = text.toByteArray(Charsets.UTF_8).size
        if (size > MAX_BYTES) errors += "the file is ${size / 1024} KB; the limit is ${MAX_BYTES / 1024} KB"
        val p =
            try {
                Compiler.compile(text)
            } catch (e: CompileError) {
                errors += "doesn't compile: " + Source(text).format(e)
                return
            } catch (e: RuntimeException) {
                // A compiler bug, not the file's: turned down all the same rather than taking the share screen or CI with it.
                errors += "doesn't compile: $e"
                return
            }
        program = p
        if (p.kind != kind) errors += "this is ${if (p.kind == OwlKind.App) "an app" else "a ${p.kind.word}"}: it goes at ${p.kind.word}s/<author>/<name>/${p.kind.word}.owl"
        val meta = p.meta
        val version = Catalog.metaText(meta["version"])
        if (page == 1) {
            val description = Catalog.metaText(meta["description"])
            when {
                description == null -> errors += "meta needs a description: meta { description: \"what it shows\" }"
                description.length !in 10..200 -> errors += "the description should be 10-200 characters"
            }
            if (version == null || !VERSION.matches(version)) errors += "meta needs a version like 1 or \"1.2.0\""
            if (Catalog.metaText(meta["license"]).isNullOrBlank()) errors += "meta needs a license, e.g. license: \"MIT\""
            when (val category = Catalog.metaText(meta["category"])) {
                null -> warnings += "no category: the store lists it under \"other\" (meta { category: \"news\" })"
                !in Catalog.CATEGORIES -> errors += "category should be one of ${Catalog.CATEGORIES.joinToString(", ")} (got \"$category\")"
            }
        }
        if (p.size == null && p.kind == OwlKind.Widget) warnings += "no size: set size: 3x2 so it's placed at the size you designed it for"
        warnings += risks(p.commands)
        // A heavy shader hangs the GPU whenever its page shows. Code put together while the widget runs is counted by
        // the launcher before it draws it.
        for (code in p.shaders.filterNotNull().distinct()) ShaderCost.problem(code)?.let { errors += "a Shader: $it" }
        warnings += costs(p)

        // A later page has no version of its own: changing it needs face.owl's to go up, which the CLI checks.
        val before = previous
        if (before != null) {
            val old = runCatching { Compiler.compile(before) }.getOrNull()
            val oldVersion = Catalog.metaText(old?.meta?.get("version"))
            if (page == 1 && version != null && oldVersion != null && Catalog.compareVersions(version, oldVersion) <= 0) {
                errors += "this changes an existing widget, so its version must go up (main has $oldVersion)"
            }
            if (old != null && (old.commands != p.commands)) {
                warnings += "the data and actions changed since the last version: installed users will be asked again"
            }
        }
    }

    /**
     * The catalog entry for this widget, app or face; a face's [pages] (its reviews of page-2.owl on) go with it: one
     * approval covers what every page runs and needs, and it needs the highest language level of them.
     */
    fun entry(
        preview: String?,
        themePreviews: Map<String, String> = emptyMap(),
        iconFile: String? = null,
        pages: List<Review> = emptyList(),
    ): CatalogEntry {
        val p = program!!
        val all = listOf(p) + pages.map { it.program!! }
        return CatalogEntry(
            id = id,
            name = p.name,
            author = author,
            version = version,
            description = Catalog.metaText(p.meta["description"]).orEmpty(),
            license = Catalog.metaText(p.meta["license"]).orEmpty(),
            path = path,
            sha256 = sha256,
            size = p.size,
            requires = emptyMap(),
            commands = all.flatMap { it.commands }.distinct(),
            preview = preview,
            // Launchers from before pages would install page 1 alone: a face with more needs one that knows them.
            owl = all.maxOf { it.level }.let { if (pages.isEmpty()) it else maxOf(it, PAGES_LEVEL) },
            category = Catalog.metaText(p.meta["category"]),
            themePreviews = themePreviews,
            icon = p.icon,
            iconFile = iconFile,
            pages = pages.map { FacePage(it.path, it.sha256) },
        )
    }

    /** A Markdown summary for the pull request, so the reviewer sees what the widget runs without reading it all. */
    fun markdown(): String {
        val p = program
        val sb = StringBuilder()
        sb.append("### ${if (errors.isEmpty()) "✅" else "❌"} `$id`${if (page > 1) ", page $page" else ""}")
        if (p != null) sb.append(" — ${p.name} ${version.ifEmpty { "?" }}")
        sb.append("\n\n")
        for (e in errors) sb.append("- ❌ ${e.replace("\n", "\n  ")}\n")
        for (w in warnings) sb.append("- ⚠️ $w\n")
        if (p != null) {
            Catalog.metaText(p.meta["description"])?.let { sb.append("\n> $it\n") }
            sb.append("\n**Commands** (${p.commands.size}):\n")
            for (c in p.commands) sb.append("\n```sh\n${c.trimEnd()}\n```\n")
        }
        return sb.toString()
    }

    companion object {
        const val MAX_BYTES = 1024 * 1024
        val PATH = Regex("""(widget|face|app)s/([a-z0-9][a-z0-9-]{0,38})/([a-z0-9][a-z0-9-]{0,38})/\1\.owl""")
        /** The first language level whose launchers install a face's other pages. */
        const val PAGES_LEVEL = 14

        /** A face's other pages, from 2 on. */
        val PAGE = Regex("""(face)s/([a-z0-9][a-z0-9-]{0,38})/([a-z0-9][a-z0-9-]{0,38})/page-([2-9]|[1-9][0-9])\.owl""")
        private val VERSION = Regex("""\d+(\.\d+){0,2}""")

        /** What in [commands] matches [RISKS], one line each: "command pipes a download into a shell: curl ... | sh". */
        fun risks(commands: List<String>): List<String> =
            commands.flatMap { cmd -> RISKS.filter { (pattern, _) -> pattern.containsMatchIn(cmd) }.map { (_, why) -> "command $why: ${cmd.lines().first().take(80)}" } }

        /**
         * What makes a widget cost more than it needs to, one line each: sources that poll very often, a
         * command that sleeps while it holds one of the few shells every widget shares, curl run once per item.
         */
        fun costs(p: Program): List<String> {
            val out = ArrayList<String>()
            for (g in p.globals) {
                if (g !is Global.Source) continue
                val every = "every ${g.every.toInt()}s"
                if (g.kind == "http" && g.every <= 10) out += "source ${g.name} fetches $every, which costs battery and data while its page shows: does it need to be that often?"
            }
            return out
        }

        /** Patterns worth showing in a static review of retained network and phone actions. */
        val RISKS =
            listOf(
                Regex("""^http GET \(a URL built from widget values\)$""") to "fetches a URL put together while the widget runs, which can send its data anywhere",
                Regex("""^http (POST|PUT|PATCH|DELETE) \(a URL built from widget values\)$""") to "sends to a URL put together while the widget runs, which can send its data anywhere",
                // An image, sound or font URL whose host comes from widget values (Compiler's webFile): it can go anywhere too.
                Regex("""^(image|sound|font) GET https://[^/\s]*…$""") to "loads a file from a server put together while the widget runs, which can send its data anywhere",
                Regex("""^read the phone's approximate location""") to "knows roughly where the phone is; check where it sends that",
                Regex("""^read events in the phone's calendars""") to "sees calendar event titles, times and locations; check nothing sends them elsewhere",
                Regex("""^read and change the AirPods""") to "reads and changes the AirPods connected to the phone; check where it sends what it reads",
                Regex("""^read Android notifications""") to "sees every notification on the phone; check nothing sends them anywhere",
                Regex("""^reply to notifications as you""") to "sends messages as you through other apps; check when it replies and what it says",
                Regex("""^press the buttons on notifications""") to "presses buttons on other apps' notifications (delete, archive, call back); check which and when",
            )
    }
}
