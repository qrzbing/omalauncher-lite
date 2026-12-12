package dev.omalauncher.theme

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.max
import kotlin.random.Random

/** Minimal Protobuf wire codec for Google Chrome NTP Backdrop API. */
internal object WallpaperProtobuf {
    data class Field(
        val number: Int,
        val wireType: Int,
        val varint: Long = 0L,
        val bytes: ByteArray = ByteArray(0),
    )

    data class DecodedImage(
        val assetId: String,
        val imageUrl: String,
        val actionUrl: String,
        val attribution: String,
    )

    data class ChromeCollection(
        val id: String,
        val name: String,
    )

    fun encodeVarint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = value
        while (true) {
            val chunk = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v != 0L) {
                out.write(chunk or 0x80)
            } else {
                out.write(chunk)
                return out.toByteArray()
            }
        }
    }

    fun encodeString(
        fieldNum: Int,
        text: String,
    ): ByteArray {
        val raw = text.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        out.write(encodeVarint(((fieldNum.toLong() shl 3) or 2L)))
        out.write(encodeVarint(raw.size.toLong()))
        out.write(raw)
        return out.toByteArray()
    }

    fun readVarint(
        buf: ByteArray,
        startOffset: Int,
    ): Pair<Long, Int> {
        var offset = startOffset
        var shift = 0
        var result = 0L
        while (offset < buf.size) {
            val b = buf[offset++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to offset
            shift += 7
            if (shift >= 64) throw IllegalArgumentException("Protobuf varint overflow")
        }
        throw IllegalArgumentException("Truncated protobuf varint")
    }

    fun parse(buf: ByteArray): List<Field> {
        var offset = 0
        val fields = ArrayList<Field>()
        while (offset < buf.size) {
            val (tag, nextOffset) = readVarint(buf, offset)
            offset = nextOffset
            val number = (tag ushr 3).toInt()
            val wireType = (tag and 0x07L).toInt()
            when (wireType) {
                0 -> {
                    val (v, after) = readVarint(buf, offset)
                    offset = after
                    fields += Field(number, wireType, varint = v)
                }
                1 -> {
                    if (offset + 8 > buf.size) throw IllegalArgumentException("Truncated protobuf fixed64")
                    val raw = buf.copyOfRange(offset, offset + 8)
                    offset += 8
                    fields += Field(number, wireType, bytes = raw)
                }
                2 -> {
                    val (lenLong, afterLen) = readVarint(buf, offset)
                    val len = lenLong.toInt()
                    offset = afterLen
                    if (len < 0 || offset + len > buf.size) throw IllegalArgumentException("Truncated protobuf length-delimited field")
                    val raw = buf.copyOfRange(offset, offset + len)
                    offset += len
                    fields += Field(number, wireType, bytes = raw)
                }
                5 -> {
                    if (offset + 4 > buf.size) throw IllegalArgumentException("Truncated protobuf fixed32")
                    val raw = buf.copyOfRange(offset, offset + 4)
                    offset += 4
                    fields += Field(number, wireType, bytes = raw)
                }
                else -> throw IllegalArgumentException("Unsupported protobuf wire type: $wireType")
            }
        }
        return fields
    }

    fun decodeImage(raw: ByteArray): DecodedImage {
        var assetId = ""
        var imageUrl = ""
        var actionUrl = ""
        val attributions = ArrayList<String>()
        for (f in parse(raw)) {
            when {
                f.number == 1 && f.wireType == 1 -> {
                    val unsigned = ByteBuffer.wrap(f.bytes).order(ByteOrder.LITTLE_ENDIAN).long
                    assetId = java.lang.Long.toUnsignedString(unsigned)
                }
                f.number == 2 && f.wireType == 2 -> imageUrl = f.bytes.toString(Charsets.UTF_8)
                f.number == 3 && f.wireType == 2 -> actionUrl = f.bytes.toString(Charsets.UTF_8)
                f.number == 4 && f.wireType == 2 -> {
                    for (af in parse(f.bytes)) {
                        if (af.number == 1 && af.wireType == 2) {
                            val text = af.bytes.toString(Charsets.UTF_8).trim()
                            if (text.isNotEmpty()) attributions += text
                        }
                    }
                }
            }
        }
        if (assetId.isEmpty() && imageUrl.isNotEmpty()) {
            assetId = sha256Hex(imageUrl).take(16)
        }
        return DecodedImage(assetId, imageUrl, actionUrl, attributions.joinToString(" / "))
    }

    fun decodeCollections(raw: ByteArray): List<ChromeCollection> {
        val out = ArrayList<ChromeCollection>()
        for (f in parse(raw)) {
            if (f.number == 1 && f.wireType == 2) {
                var id = ""
                var name = ""
                for (cf in parse(f.bytes)) {
                    when {
                        cf.number == 1 && cf.wireType == 2 -> id = cf.bytes.toString(Charsets.UTF_8)
                        cf.number == 2 && cf.wireType == 2 -> name = cf.bytes.toString(Charsets.UTF_8)
                    }
                }
                if (id.isNotEmpty()) out += ChromeCollection(id, name.ifEmpty { id })
            }
        }
        return out
    }
}

internal object WallpaperIO {
    private const val USER_AGENT = "Omalauncher-Wallpaper/1.0"
    private const val MAX_IMAGE_BYTES = 40L * 1024L * 1024L
    private const val MIN_IMAGE_BYTES = 1024L
    private const val MAX_REDIRECTS = 5

    val CHROME_FILTERING_LABELS =
        listOf(
            "chrome_desktop_ntp",
            "chrome_desktop_ntp.panorama",
            "chrome_desktop_ntp.gm3",
        )

    private val SAFE_NAME = Regex("[^A-Za-z0-9._-]+")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "avif", "heif", "heic", "bmp")

    fun isValidImageBytes(header: ByteArray): Boolean {
        if (header.size < 12) return false
        if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) return true // JPEG
        if (header[0] == 0x89.toByte() && header[1] == 0x50.toByte() && header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte() && header[4] == 0x0D.toByte() && header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() && header[7] == 0x0A.toByte()
        ) {
            return true // PNG
        }
        if (header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() && header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            return true // WebP
        }
        val head6 = header.copyOfRange(0, 6).toString(Charsets.ISO_8859_1)
        if (head6 == "GIF87a" || head6 == "GIF89a") return true
        if (header[0] == 'B'.code.toByte() && header[1] == 'M'.code.toByte()) return true // BMP
        val ftyp = header.copyOfRange(4, 8).toString(Charsets.ISO_8859_1)
        if (ftyp == "ftyp") return true // AVIF / HEIF
        return false
    }

    fun isValidImageFile(file: File): Boolean =
        runCatching {
            if (!file.isFile || file.length() < MIN_IMAGE_BYTES) return false
            val buf = ByteArray(16)
            val read = file.inputStream().use { it.read(buf) }
            read >= 12 && isValidImageBytes(buf)
        }.getOrDefault(false)

    fun safeFilenamePart(text: String): String {
        val cleaned = SAFE_NAME.replace(text, "_").trim('.', '_', '-')
        return (if (cleaned.isEmpty()) sha256Hex(text).take(16) else cleaned).take(96)
    }

    fun addGoogleImageOptions(
        url: String,
        width: Int,
        height: Int,
    ): String {
        val path = runCatching { URL(url).path }.getOrDefault(url)
        val last = path.substringAfterLast('/')
        if ('=' in last) return url
        val w = max(width, 1080)
        val h = max(height, 1080)
        return "$url=w$w-h$h-p-k-no-nd-mv"
    }

    fun targetDimensions(
        screenWidth: Int,
        screenHeight: Int,
    ): Pair<Int, Int> {
        val w = screenWidth.coerceAtLeast(1080)
        val h = screenHeight.coerceAtLeast(1080)
        // Leave a little horizontal margin on portrait screens so home page parallax can pan cleanly.
        val wideW = if (h > w) max(w * 5 / 4, 1440) else max(w, 1920)
        val tallH = if (h > w) max(h, 1920) else max(h, 1080)
        return wideW to tallH
    }

    fun httpFetch(
        url: String,
        data: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 20_000,
    ): ByteArray {
        val conn = openWithRedirects(url, data, headers, timeoutMs)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    fun downloadImage(
        url: String,
        dest: File,
        timeoutMs: Int = 20_000,
        reuseExisting: Boolean = true,
    ): File {
        if (reuseExisting && isValidImageFile(dest)) {
            dest.setLastModified(System.currentTimeMillis())
            return dest
        }
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, ".${dest.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        try {
            val conn = openWithRedirects(url, null, emptyMap(), timeoutMs)
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code for $url")
                var total = 0L
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_IMAGE_BYTES) throw IOException("Image exceeds size limit: $url")
                            output.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (!isValidImageFile(tmp)) throw IOException("Downloaded file is not a valid image: $url")
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            return dest
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun openWithRedirects(
        startUrl: String,
        data: ByteArray?,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpURLConnection {
        var current = startUrl
        var method = if (data != null) "POST" else "GET"
        var body = data
        repeat(MAX_REDIRECTS + 1) { hop ->
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = method
                setRequestProperty("User-Agent", USER_AGENT)
                for ((k, v) in headers) setRequestProperty(k, v)
                if (body != null) {
                    doOutput = true
                    outputStream.use { it.write(body) }
                }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || hop == MAX_REDIRECTS) throw IOException("Redirect failed ($code) for $current")
                current = URL(URL(current), loc).toString()
                if (code == 303) {
                    method = "GET"
                    body = null
                }
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects for $startUrl")
    }

    fun pruneImageCache(
        imagesDir: File,
        maxImages: Int,
        keepPaths: Set<String>,
    ) {
        if (maxImages <= 0 || !imagesDir.isDirectory) return
        val files =
            imagesDir
                .walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".") }
                .sortedByDescending { it.lastModified() }
                .toList()
        if (files.size <= maxImages) return
        val (protected, evictable) =
            files.partition { file ->
                val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                canonical in keepPaths || file.absolutePath in keepPaths
            }
        val keepOthers = (maxImages - protected.size).coerceAtLeast(0)
        for (file in evictable.drop(keepOthers)) {
            file.delete()
        }
    }

    fun pickCachedFallback(
        imagesDir: File,
        avoidPaths: Set<String>,
        random: Random = Random.Default,
    ): File? {
        if (!imagesDir.isDirectory) return null
        val all =
            imagesDir
                .walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".") && isValidImageFile(it) }
                .toList()
        if (all.isEmpty()) return null
        val fresh = all.filter { it.absolutePath !in avoidPaths }
        val pool = if (fresh.isNotEmpty()) fresh else all
        return pool[random.nextInt(pool.size)]
    }

    fun isImageMimeOrName(
        mime: String?,
        name: String?,
    ): Boolean {
        if (mime != null && mime.startsWith("image/") && mime != "image/svg+xml") return true
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return ext in IMAGE_EXTS
    }

    fun folderDisplayName(uriString: String): String {
        val decoded = Uri.decode(uriString)
        val afterTree = decoded.substringAfter("/tree/", decoded)
        val afterColon = afterTree.substringAfter(':', afterTree)
        return afterColon.ifBlank { afterTree }
    }
}

internal fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

internal data class WallpaperFetchResult(
    val source: String,
    val itemKey: String,
    val file: File,
    val title: String = "",
    val attribution: String = "",
    val collection: String = "",
)

internal class WallpaperCatalogCache(
    private val dir: File,
) {
    fun readFresh(
        name: String,
        ttlHours: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): JSONArray? {
        val obj = readFile(name) ?: return null
        val fetchedAt = obj.optLong("fetched_at", 0L)
        if (nowMs - fetchedAt <= ttlHours * 3_600_000L) {
            return obj.optJSONArray("items")?.takeIf { it.length() > 0 }
        }
        return null
    }

    fun readStale(name: String): JSONArray? = readFile(name)?.optJSONArray("items")?.takeIf { it.length() > 0 }

    fun write(
        name: String,
        items: JSONArray,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        dir.mkdirs()
        val payload = JSONObject().put("fetched_at", nowMs).put("items", items)
        val target = File(dir, name)
        val tmp = File(dir, ".$name.${UUID.randomUUID().toString().take(8)}.tmp")
        try {
            tmp.writeText(payload.toString())
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            tmp.delete()
        }
    }

    private fun readFile(name: String): JSONObject? =
        runCatching {
            val file = File(dir, name)
            if (!file.isFile) null else JSONObject(file.readText())
        }.getOrNull()
}

internal class BingWallpaperProvider(
    private val config: BingSourceConfig,
    private val catalogCache: WallpaperCatalogCache,
    private val imagesDir: File,
    private val timeoutMs: Int,
) {
    fun fetch(
        history: Set<String>,
        random: Random = Random.Default,
    ): WallpaperFetchResult {
        val catalog = loadCatalog()
        val indices = catalog.indices.shuffled(random)
        val chosen =
            indices.firstOrNull { "bing:${catalog[it].id}" !in history }?.let { catalog[it] }
                ?: catalog[indices.first()]
        val dest = File(imagesDir, "${chosen.id}.jpg")
        var lastErr: Exception? = null
        for (url in listOf(chosen.url, chosen.fallbackUrl).filter { it.isNotBlank() }) {
            try {
                val file = WallpaperIO.downloadImage(url, dest, timeoutMs)
                return WallpaperFetchResult(
                    source = WallpaperConfig.SOURCE_BING,
                    itemKey = "bing:${chosen.id}",
                    file = file,
                    title = chosen.title,
                    attribution = chosen.attribution,
                )
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw IOException("Bing wallpaper download failed: ${lastErr?.message}", lastErr)
    }

    private data class Item(
        val id: String,
        val url: String,
        val fallbackUrl: String,
        val title: String,
        val attribution: String,
    )

    private fun loadCatalog(): List<Item> {
        val base = config.baseUrl.trimEnd('/')
        val sig = sha256Hex("$base|${config.markets.sorted().joinToString(",")}|${config.days}").take(12)
        val cacheName = "bing_$sig.json"
        catalogCache.readFresh(cacheName, config.catalogTtlHours)?.let { return parseItems(it) }

        val dedup = LinkedHashMap<String, Item>()
        for (market in config.markets) {
            runCatching { fetchMarket(base, market, config.days) }.getOrNull()?.forEach { item ->
                dedup.putIfAbsent(item.id, item)
            }
        }
        if (dedup.isNotEmpty()) {
            val list = dedup.values.toList()
            catalogCache.write(cacheName, encodeItems(list))
            return list
        }
        catalogCache.readStale(cacheName)?.let { return parseItems(it) }
        throw IOException("Failed to fetch Bing wallpaper catalog")
    }

    private fun fetchMarket(
        base: String,
        market: String,
        days: Int,
    ): List<Item> {
        val n = days.coerceIn(1, 8)
        val mkt = URLEncoder.encode(market, "UTF-8")
        val raw = WallpaperIO.httpFetch("$base/HPImageArchive.aspx?format=js&idx=0&n=$n&uhd=1&mkt=$mkt", timeoutMs = timeoutMs)
        val arr = JSONObject(raw.toString(Charsets.UTF_8)).optJSONArray("images") ?: return emptyList()
        val out = ArrayList<Item>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val urlbase = e.optString("urlbase", "")
            if (urlbase.isBlank()) continue
            val fallbackRel = e.optString("url", "")
            val fallbackUrl = if (fallbackRel.startsWith("/")) "$base$fallbackRel" else fallbackRel
            out +=
                Item(
                    id = WallpaperIO.safeFilenamePart(urlbase.substringAfter("id=", urlbase)),
                    url = "$base${urlbase}_UHD.jpg",
                    fallbackUrl = fallbackUrl,
                    title = e.optString("title", ""),
                    attribution = e.optString("copyright", ""),
                )
        }
        return out
    }

    private fun encodeItems(items: List<Item>): JSONArray =
        JSONArray().apply {
            for (item in items) {
                put(
                    JSONObject()
                        .put("id", item.id)
                        .put("url", item.url)
                        .put("fallback_url", item.fallbackUrl)
                        .put("title", item.title)
                        .put("attribution", item.attribution),
                )
            }
        }

    private fun parseItems(arr: JSONArray): List<Item> =
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id", "")
            val url = o.optString("url", "")
            if (id.isBlank() || url.isBlank()) return@mapNotNull null
            Item(id, url, o.optString("fallback_url", ""), o.optString("title", ""), o.optString("attribution", ""))
        }
}

internal class ChromeNtpWallpaperProvider(
    private val config: ChromeSourceConfig,
    private val catalogCache: WallpaperCatalogCache,
    private val imagesDir: File,
    private val timeoutMs: Int,
) {
    fun listCollections(): List<WallpaperProtobuf.ChromeCollection> {
        val base = config.baseUrl.trimEnd('/')
        val out = ByteArrayOutputStream()
        out.write(WallpaperProtobuf.encodeString(1, config.language))
        for (label in WallpaperIO.CHROME_FILTERING_LABELS) {
            out.write(WallpaperProtobuf.encodeString(3, label))
        }
        val raw =
            WallpaperIO.httpFetch(
                "$base/cast/chromecast/home/wallpaper/collections?rt=b",
                data = out.toByteArray(),
                headers = mapOf("Content-Type" to "application/x-protobuf"),
                timeoutMs = timeoutMs,
            )
        return WallpaperProtobuf.decodeCollections(raw)
    }

    fun fetch(
        width: Int,
        height: Int,
        history: Set<String>,
        random: Random = Random.Default,
    ): WallpaperFetchResult {
        val collections = resolveCollections()
        val catalogs = loadCatalogs(collections)
        val colIds = catalogs.keys.toList().shuffled(random)
        var chosen: Item? = null
        for (cid in colIds) {
            val items = catalogs[cid].orEmpty().shuffled(random)
            val pick = items.firstOrNull { "chrome:${it.assetId}" !in history }
            if (pick != null) {
                chosen = pick
                break
            }
        }
        if (chosen == null) {
            val fallbackList = catalogs[colIds.first()].orEmpty()
            chosen = fallbackList[random.nextInt(fallbackList.size)]
        }
        val dlUrl = WallpaperIO.addGoogleImageOptions(chosen.imageUrl, width, height)
        val filename =
            "${WallpaperIO.safeFilenamePart(chosen.collection)}_${WallpaperIO.safeFilenamePart(chosen.assetId)}_${width}x$height.jpg"
        val file = WallpaperIO.downloadImage(dlUrl, File(imagesDir, filename), timeoutMs)
        return WallpaperFetchResult(
            source = WallpaperConfig.SOURCE_CHROME,
            itemKey = "chrome:${chosen.assetId}",
            file = file,
            title = chosen.collection,
            attribution = chosen.attribution,
            collection = chosen.collection,
        )
    }

    private data class Item(
        val assetId: String,
        val imageUrl: String,
        val attribution: String,
        val collection: String,
    )

    private fun resolveCollections(): List<String> {
        val configured = config.collections
        if (configured.isNotEmpty() && "all" !in configured) return configured
        val discovered = listCollections().map { it.id }
        if (discovered.isEmpty()) throw IOException("No Chrome NTP collections available")
        return discovered
    }

    private fun loadCatalogs(collections: List<String>): Map<String, List<Item>> {
        val base = config.baseUrl.trimEnd('/')
        val result = LinkedHashMap<String, List<Item>>()
        for (cid in collections) {
            val sig = sha256Hex("$base|${config.language}|$cid").take(12)
            val cacheName = "chrome_${WallpaperIO.safeFilenamePart(cid)}_$sig.json"
            val cached = catalogCache.readFresh(cacheName, config.catalogTtlHours)?.let { parseItems(it, cid) }
            if (!cached.isNullOrEmpty()) {
                result[cid] = cached
                continue
            }
            val fetched = runCatching { fetchCollectionImages(base, cid) }.getOrNull()
            if (!fetched.isNullOrEmpty()) {
                catalogCache.write(cacheName, encodeItems(fetched))
                result[cid] = fetched
                continue
            }
            val stale = catalogCache.readStale(cacheName)?.let { parseItems(it, cid) }
            if (!stale.isNullOrEmpty()) result[cid] = stale
        }
        if (result.isEmpty()) throw IOException("Failed to fetch Chrome NTP collections")
        return result
    }

    private fun fetchCollectionImages(
        base: String,
        collectionId: String,
    ): List<Item> {
        val out = ByteArrayOutputStream()
        out.write(WallpaperProtobuf.encodeString(1, collectionId))
        out.write(WallpaperProtobuf.encodeString(2, config.language))
        val raw =
            WallpaperIO.httpFetch(
                "$base/cast/chromecast/home/wallpaper/collection-images?rt=b",
                data = out.toByteArray(),
                headers = mapOf("Content-Type" to "application/x-protobuf"),
                timeoutMs = timeoutMs,
            )
        val items = ArrayList<Item>()
        for (f in WallpaperProtobuf.parse(raw)) {
            if (f.number == 1 && f.wireType == 2) {
                val info = WallpaperProtobuf.decodeImage(f.bytes)
                if (info.imageUrl.isNotBlank()) {
                    items += Item(info.assetId, info.imageUrl, info.attribution, collectionId)
                }
            }
        }
        return items
    }

    private fun encodeItems(items: List<Item>): JSONArray =
        JSONArray().apply {
            for (item in items) {
                put(
                    JSONObject()
                        .put("asset_id", item.assetId)
                        .put("image_url", item.imageUrl)
                        .put("attribution", item.attribution)
                        .put("collection", item.collection),
                )
            }
        }

    private fun parseItems(
        arr: JSONArray,
        defaultCollection: String,
    ): List<Item> =
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("image_url", "")
            val id = o.optString("asset_id", "")
            if (url.isBlank() || id.isBlank()) return@mapNotNull null
            Item(id, url, o.optString("attribution", ""), o.optString("collection", defaultCollection))
        }
}

internal class EarthViewWallpaperProvider(
    private val config: EarthViewSourceConfig,
    private val catalogCache: WallpaperCatalogCache,
    private val imagesDir: File,
    private val timeoutMs: Int,
) {
    fun fetch(
        history: Set<String>,
        random: Random = Random.Default,
    ): WallpaperFetchResult {
        val base = config.baseUrl.trimEnd('/')
        val slugs = loadSlugs(base)
        val sample = slugs.shuffled(random).take(16)
        val ordered = sample.filter { "earthview:$it" !in history } + sample.filter { "earthview:$it" in history }
        var lastErr: Exception? = null
        for (slug in ordered) {
            try {
                val raw = WallpaperIO.httpFetch("$base/_api/${URLEncoder.encode(slug, "UTF-8")}.json", timeoutMs = timeoutMs)
                val detail = JSONObject(raw.toString(Charsets.UTF_8))
                var photoUrl = detail.optString("photoUrl", "").trim()
                if (photoUrl.isBlank()) throw IOException("Missing photoUrl for $slug")
                if (photoUrl.startsWith("//")) {
                    photoUrl = "https:$photoUrl"
                } else if (!photoUrl.startsWith("http://") && !photoUrl.startsWith("https://")) {
                    photoUrl = "https://$photoUrl"
                }
                val photoId = WallpaperIO.safeFilenamePart(detail.optString("id", "").ifBlank { slug })
                val file = WallpaperIO.downloadImage(photoUrl, File(imagesDir, "$photoId.jpg"), timeoutMs)
                val place = listOf(detail.optString("region", ""), detail.optString("country", "")).filter { it.isNotBlank() && it != "-" }.joinToString(", ")
                val title = detail.optString("name", "").ifBlank { place.ifBlank { slug } }
                return WallpaperFetchResult(
                    source = WallpaperConfig.SOURCE_EARTHVIEW,
                    itemKey = "earthview:$slug",
                    file = file,
                    title = title,
                    attribution = detail.optString("attribution", ""),
                )
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw IOException("Earth View wallpaper download failed: ${lastErr?.message}", lastErr)
    }

    private fun loadSlugs(base: String): List<String> {
        val cacheName = "earthview_${sha256Hex(base).take(12)}.json"
        catalogCache.readFresh(cacheName, config.catalogTtlHours)?.let { return parseSlugs(it) }
        val fetched =
            runCatching {
                val raw = WallpaperIO.httpFetch("$base/_api/photos.json", timeoutMs = timeoutMs)
                val arr = JSONArray(raw.toString(Charsets.UTF_8))
                val slugs = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val slug = arr.optJSONObject(i)?.optString("slug", "").orEmpty()
                    if (slug.isNotBlank()) slugs += slug
                }
                slugs
            }.getOrNull()
        if (!fetched.isNullOrEmpty()) {
            val arr = JSONArray()
            for (s in fetched) arr.put(s)
            catalogCache.write(cacheName, arr)
            return fetched
        }
        catalogCache.readStale(cacheName)?.let { return parseSlugs(it) }
        throw IOException("Failed to fetch Google Earth View catalog")
    }

    private fun parseSlugs(arr: JSONArray): List<String> =
        (0 until arr.length()).mapNotNull { i -> arr.optString(i, "").takeIf { it.isNotBlank() } }
}

internal class CustomUrlWallpaperProvider(
    private val config: CustomSourceConfig,
    private val imagesDir: File,
    private val timeoutMs: Int,
) {
    fun fetch(random: Random = Random.Default): WallpaperFetchResult {
        val urls = config.urls.filter { it.startsWith("http://") || it.startsWith("https://") }
        if (urls.isEmpty()) throw IOException("No custom wallpaper URLs configured")
        val shuffled = urls.shuffled(random)
        var lastErr: Exception? = null
        for (url in shuffled) {
            try {
                // Random-redirect APIs return a fresh image from the same URL, so always fetch anew.
                val token = UUID.randomUUID().toString().take(8)
                val dest = File(imagesDir, "custom_${sha256Hex(url).take(8)}_$token.jpg")
                val file = WallpaperIO.downloadImage(url, dest, timeoutMs, reuseExisting = false)
                val host = runCatching { URL(url).host }.getOrDefault(url)
                return WallpaperFetchResult(
                    source = WallpaperConfig.SOURCE_CUSTOM,
                    itemKey = "custom:$token",
                    file = file,
                    title = host,
                    attribution = url,
                )
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw IOException("Custom wallpaper download failed: ${lastErr?.message}", lastErr)
    }
}

internal class LocalFolderWallpaperProvider(
    private val context: Context,
    private val config: LocalSourceConfig,
    private val imagesDir: File,
) {
    private data class DocEntry(
        val uri: Uri,
        val name: String,
        val folderLabel: String,
    )

    fun fetch(
        history: Set<String>,
        random: Random = Random.Default,
    ): WallpaperFetchResult {
        if (config.folders.isEmpty()) throw IOException("No local wallpaper folders configured")
        val entries = ArrayList<DocEntry>()
        for (folder in config.folders) {
            val treeUri = runCatching { Uri.parse(folder) }.getOrNull() ?: continue
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val label = WallpaperIO.folderDisplayName(folder)
            scanDirectory(treeUri, rootDocId, label, depth = 0, out = entries)
        }
        if (entries.isEmpty()) throw IOException("No images found in configured local folders")
        val shuffled = entries.shuffled(random)
        val chosen = shuffled.firstOrNull { "local:${it.uri}" !in history } ?: shuffled.first()
        val ext = chosen.name.substringAfterLast('.', "jpg").lowercase().take(5).ifBlank { "jpg" }
        val dest = File(imagesDir, "${sha256Hex(chosen.uri.toString()).take(16)}.$ext")
        if (!WallpaperIO.isValidImageFile(dest)) {
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, ".${dest.name}.${UUID.randomUUID().toString().take(8)}.tmp")
            try {
                val input = context.contentResolver.openInputStream(chosen.uri) ?: throw IOException("Cannot read ${chosen.name}")
                input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                if (!WallpaperIO.isValidImageFile(tmp)) throw IOException("Not a valid image: ${chosen.name}")
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
        } else {
            dest.setLastModified(System.currentTimeMillis())
        }
        return WallpaperFetchResult(
            source = WallpaperConfig.SOURCE_LOCAL,
            itemKey = "local:${chosen.uri}",
            file = dest,
            title = chosen.name.substringBeforeLast('.'),
            attribution = chosen.folderLabel,
        )
    }

    private fun scanDirectory(
        treeUri: Uri,
        docId: String,
        folderLabel: String,
        depth: Int,
        out: MutableList<DocEntry>,
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext() && out.size < MAX_FILES) {
                    val childId = if (idIdx >= 0) cursor.getString(idIdx) else null
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    if (childId.isNullOrBlank() || name.isNullOrBlank() || name.startsWith(".")) continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        scanDirectory(treeUri, childId, folderLabel, depth + 1, out)
                    } else if (WallpaperIO.isImageMimeOrName(mime, name)) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        out += DocEntry(docUri, name, folderLabel)
                    }
                }
            }
        }.getOrNull()
    }

    private companion object {
        const val MAX_DEPTH = 4
        const val MAX_FILES = 2000
    }
}

internal class ThemeWallpaperProvider(
    private val currentTheme: () -> OmarchyTheme?,
) {
    fun fetch(
        history: Set<String>,
        random: Random = Random.Default,
    ): WallpaperFetchResult {
        val theme = currentTheme() ?: throw IOException("No theme loaded")
        val files = theme.backgrounds().filter { it.isFile }
        if (files.isEmpty()) throw IOException("Current theme has no backgrounds")
        val shuffled = files.shuffled(random)
        val chosen = shuffled.firstOrNull { "theme:${it.absolutePath}" !in history } ?: shuffled.first()
        return WallpaperFetchResult(
            source = WallpaperConfig.SOURCE_THEME,
            itemKey = "theme:${chosen.absolutePath}",
            file = chosen,
            title = chosen.nameWithoutExtension,
            attribution = theme.title,
        )
    }
}
