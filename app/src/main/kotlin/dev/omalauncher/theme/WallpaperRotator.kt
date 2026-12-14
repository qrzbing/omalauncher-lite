package dev.omalauncher.theme

import android.app.WallpaperManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.PersistableBundle
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.ui.wallpaperCrop
import dev.omalauncher.upgrade.SyncedFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlin.random.Random

private const val TAG = "wallpapers"

internal data class WallpaperState(
    val active: WallpaperMeta? = null,
    val lastRotatedAt: Long = 0L,
    val history: List<String> = emptyList(),
    val roundRobinIndex: Int = 0,
) {
    fun toJson(): JSONObject =
        JSONObject().apply {
            active?.let { m ->
                put(
                    "active",
                    JSONObject()
                        .put("path", m.path)
                        .put("source", m.source)
                        .put("item_key", m.itemKey)
                        .put("title", m.title)
                        .put("attribution", m.attribution)
                        .put("collection", m.collection)
                        .put("updated_at", m.updatedAt),
                )
            }
            put("last_rotated_at", lastRotatedAt)
            put("round_robin_index", roundRobinIndex)
            put("history", JSONArray(history))
        }

    companion object {
        fun fromJson(obj: JSONObject?): WallpaperState {
            if (obj == null) return WallpaperState()
            val activeObj = obj.optJSONObject("active")
            val active =
                activeObj?.let { m ->
                    val path = m.optString("path", "")
                    if (path.isBlank()) {
                        null
                    } else {
                        WallpaperMeta(
                            path = path,
                            source = m.optString("source", ""),
                            itemKey = m.optString("item_key", ""),
                            title = m.optString("title", ""),
                            attribution = m.optString("attribution", ""),
                            collection = m.optString("collection", ""),
                            updatedAt = m.optLong("updated_at", 0L),
                        )
                    }
                }
            val histArr = obj.optJSONArray("history")
            val history =
                if (histArr == null) {
                    emptyList()
                } else {
                    (0 until histArr.length()).mapNotNull { i -> histArr.optString(i, "").takeIf { it.isNotBlank() } }
                }
            return WallpaperState(
                active = active,
                lastRotatedAt = obj.optLong("last_rotated_at", 0L),
                history = history,
                roundRobinIndex = obj.optInt("round_robin_index", 0),
            )
        }
    }
}

internal fun orderWallpaperSources(
    sources: List<String>,
    strategy: WallpaperStrategy,
    weights: (String) -> Int,
    roundRobinIndex: Int,
    random: Random = Random.Default,
): Pair<List<String>, Int> {
    if (sources.isEmpty()) return emptyList<String>() to 0
    if (strategy == WallpaperStrategy.RoundRobin) {
        val start = Math.floorMod(roundRobinIndex, sources.size)
        val ordered = List(sources.size) { i -> sources[(start + i) % sources.size] }
        return ordered to ((start + 1) % sources.size)
    }
    val remaining = sources.toMutableList()
    val ordered = ArrayList<String>(sources.size)
    while (remaining.isNotEmpty()) {
        val total = remaining.sumOf { weights(it).coerceAtLeast(1) }
        var pick = random.nextInt(total)
        var chosenIdx = 0
        for (i in remaining.indices) {
            pick -= weights(remaining[i]).coerceAtLeast(1)
            if (pick < 0) {
                chosenIdx = i
                break
            }
        }
        ordered += remaining.removeAt(chosenIdx)
    }
    return ordered to roundRobinIndex
}

internal fun isWallpaperDue(
    enabled: Boolean,
    intervalMinutes: Int,
    lastRotatedAt: Long,
    nowMs: Long,
): Boolean {
    if (!enabled) return false
    val intervalMs = intervalMinutes.coerceAtLeast(5) * 60_000L
    return lastRotatedAt <= 0L || nowMs - lastRotatedAt >= intervalMs
}

internal fun shouldRotateFromJob(
    enabled: Boolean,
    intervalMinutes: Int,
    lastRotatedAt: Long,
    nowMs: Long,
    screenInteractive: Boolean,
): Boolean = screenInteractive && isWallpaperDue(enabled, intervalMinutes, lastRotatedAt, nowMs)

internal fun wallpaperJobNeedsSchedule(
    existingPeriodMs: Long?,
    existingNetType: Int?,
    desiredPeriodMs: Long,
    desiredNetType: Int,
): Boolean = existingPeriodMs != desiredPeriodMs || existingNetType != desiredNetType

internal fun appendWallpaperHistory(
    history: List<String>,
    key: String,
    maxSize: Int,
): List<String> {
    if (key.isBlank() || maxSize <= 0) return history.takeLast(maxSize.coerceAtLeast(0))
    return (history.filter { it != key } + key).takeLast(maxSize)
}

internal fun prioritizeReadySources(
    ordered: List<String>,
    cooldownUntil: Map<String, Long>,
    nowMs: Long,
): List<String> {
    if (ordered.size <= 1 || cooldownUntil.isEmpty()) return ordered
    val (ready, cooled) = ordered.partition { (cooldownUntil[it] ?: 0L) <= nowMs }
    return ready + cooled
}

internal fun nextForegroundWaitMs(
    intervalMinutes: Int,
    lastRotatedAt: Long,
    retryAfterMs: Long,
    nowMs: Long,
    minWaitMs: Long = 5_000L,
): Long {
    val intervalMs = intervalMinutes.coerceAtLeast(5) * 60_000L
    val dueAt = if (lastRotatedAt <= 0L) nowMs else lastRotatedAt + intervalMs
    val targetAt = maxOf(dueAt, retryAfterMs)
    return (targetAt - nowMs).coerceAtLeast(minWaitMs)
}

class WallpaperRotator(
    private val context: Context,
    private val themes: ThemeStore,
) {
    private val styleDir = LauncherData.styleDir(context)
    private val dataDir = LauncherData.wallpaperDir(context)
    private val catalogsDir = File(dataDir, "catalogs")
    private val imagesDir = File(dataDir, "images")
    private val stateFile = File(dataDir, STATE_FILE)

    private var table = LinkedHashMap<String, Any>()
    private val synced =
        SyncedFile(File(styleDir, WallpaperFile.FILE), File(styleDir, WallpaperFile.ERRORS), "auto wallpaper") {
            Toml.write(table, WallpaperFile.HEADER)
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ioExecutor =
        Executors.newCachedThreadPool { r ->
            Thread(r, "wallpaper-io").apply { isDaemon = true }
        }
    private val sourceCooldownUntil = ConcurrentHashMap<String, Long>()
    private var activeJob: Deferred<Boolean>? = null
    private var activeManual = false
    private var activeGeneration = 0L
    private var retryAfterMs = 0L
    private var timerJob: Job? = null
    private var homeVisible = false

    var config by mutableStateOf(WallpaperConfig())
        private set

    var active by mutableStateOf<WallpaperMeta?>(null)
        private set

    var lastRotatedAt by mutableStateOf(0L)
        private set

    var rotating by mutableStateOf(false)
        private set

    var lastError by mutableStateOf<String?>(null)
        private set

    internal var chromeCollections by mutableStateOf<List<WallpaperProtobuf.ChromeCollection>>(emptyList())
        private set

    var loadingCollections by mutableStateOf(false)
        private set

    val errors get() = synced.errors

    val configFile: File get() = File(styleDir, WallpaperFile.FILE)

    private var persisted = WallpaperState()

    init {
        val text = synced.open()
        if (text == null) {
            table = WallpaperFile.encode(table, config)
            synced.create()
        } else {
            readConfig(text)
        }
        persisted = readState(stateFile)
        active = persisted.active?.takeIf { File(it.path).isFile }
        lastRotatedAt = persisted.lastRotatedAt
    }

    fun stopForRestore() = synced.stop()

    fun start() {
        synced.start { text ->
            val old = config
            readConfig(text)
            if (text.isEmpty() && !synced.exists) synced.save()
            if (config != old) {
                sourceCooldownUntil.clear()
                retryAfterMs = 0L
                if (old.enabled && !config.enabled && !activeManual) cancelRotation()
                rescheduleJob()
                restartForegroundTimer()
            }
        }
        rescheduleJob()
        active?.let { meta ->
            scope.launch { themes.applyRotatedBackground(File(meta.path)) }
        }
    }

    fun update(change: (WallpaperConfig) -> WallpaperConfig) {
        val prev = config
        val next = change(prev)
        if (next == prev) return
        config = next
        sourceCooldownUntil.clear()
        retryAfterMs = 0L
        if (prev.enabled && !next.enabled && !activeManual) cancelRotation()
        table = WallpaperFile.encode(table, next)
        synced.save()
        rescheduleJob()
        restartForegroundTimer()
        if (!prev.enabled && next.enabled && active == null) {
            scope.launch { rotateNow(manual = false) }
        }
    }

    fun addLocalFolder(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure { Log.w(TAG, "cannot persist folder permission for $uri", it) }
        val text = uri.toString()
        update { cfg ->
            val folders = (cfg.local.folders + text).distinct()
            val sources = if (WallpaperConfig.SOURCE_LOCAL in cfg.sources) cfg.sources else WallpaperConfig.ALL_SOURCES.filter { it in cfg.sources || it == WallpaperConfig.SOURCE_LOCAL }
            cfg.copy(sources = sources, local = cfg.local.copy(folders = folders))
        }
    }

    fun removeLocalFolder(uriString: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uriString), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.onFailure { Log.w(TAG, "cannot release folder permission for $uriString", it) }
        update { cfg -> cfg.copy(local = cfg.local.copy(folders = cfg.local.folders.filter { it != uriString })) }
    }

    fun addCustomUrl(url: String) {
        val cleaned = url.trim()
        if (!cleaned.startsWith("http://") && !cleaned.startsWith("https://")) return
        update { cfg ->
            val urls = (cfg.custom.urls + cleaned).distinct()
            val sources = if (WallpaperConfig.SOURCE_CUSTOM in cfg.sources) cfg.sources else WallpaperConfig.ALL_SOURCES.filter { it in cfg.sources || it == WallpaperConfig.SOURCE_CUSTOM }
            cfg.copy(sources = sources, custom = cfg.custom.copy(urls = urls))
        }
    }

    fun removeCustomUrl(url: String) {
        update { cfg -> cfg.copy(custom = cfg.custom.copy(urls = cfg.custom.urls.filter { it != url })) }
    }

    fun rotateNext() {
        scope.launch { rotateNow(manual = true) }
    }

    fun clearActiveOverride() {
        cancelRotation()
        val now = System.currentTimeMillis()
        // Defer the next scheduled rotation so switching theme or background isn't immediately overwritten on home resume.
        val deferNext = config.enabled
        val nextLastRotated = if (deferNext) maxOf(persisted.lastRotatedAt, now) else persisted.lastRotatedAt
        if (active == null && persisted.active == null && nextLastRotated == persisted.lastRotatedAt) return
        active = null
        lastRotatedAt = nextLastRotated
        retryAfterMs = 0L
        persisted = persisted.copy(active = null, lastRotatedAt = nextLastRotated)
        writeState(stateFile, persisted)
        if (deferNext) restartForegroundTimer()
    }

    fun onHomeStarted() {
        homeVisible = true
        rescheduleJob()
        restartForegroundTimer(checkImmediately = true)
    }

    fun onHomeStopped() {
        homeVisible = false
        timerJob?.cancel()
        timerJob = null
    }

    suspend fun checkDue(): Boolean {
        val cfg = config
        val now = System.currentTimeMillis()
        if (activeJob?.isActive == true || now < retryAfterMs) return false
        if (!isWallpaperDue(cfg.enabled, cfg.intervalMinutes, persisted.lastRotatedAt, now)) return false
        val ok = rotateNow(manual = false)
        if (!ok && activeJob == null) {
            retryAfterMs = System.currentTimeMillis() + minOf(AUTO_RETRY_BACKOFF_MS, cfg.intervalMinutes.coerceAtLeast(5) * 60_000L)
        }
        return ok
    }

    suspend fun rotateFromJob(): Boolean {
        val cfg = config
        if (!shouldRotateFromJob(cfg.enabled, cfg.intervalMinutes, persisted.lastRotatedAt, System.currentTimeMillis(), isScreenInteractive())) {
            return false
        }
        return rotateNow(manual = false)
    }

    private fun isScreenInteractive(): Boolean =
        runCatching { context.getSystemService(PowerManager::class.java)?.isInteractive ?: true }.getOrDefault(true)

    suspend fun refreshChromeCollections() {
        if (loadingCollections) return
        loadingCollections = true
        try {
            val cfg = config
            val provider =
                ChromeNtpWallpaperProvider(
                    cfg.chrome,
                    WallpaperCatalogCache(catalogsDir),
                    File(imagesDir, WallpaperConfig.SOURCE_CHROME),
                    cfg.timeoutSeconds * 1000,
                )
            val control = FetchControl()
            val timeoutMs = minOf(cfg.timeoutSeconds * 1000L, WallpaperIO.MAX_HEADER_TIMEOUT_MS + 2_000L)
            val cols =
                runCatching {
                    runBlockingCancellable(control, timeoutMs) { provider.listCollections(control) }
                }.onFailure { if (it is CancellationException && it !is TimeoutCancellationException) throw it }
                    .getOrDefault(emptyList())
            if (cols.isNotEmpty()) chromeCollections = cols
        } finally {
            loadingCollections = false
        }
    }

    suspend fun rotateNow(manual: Boolean = true): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val existing = activeJob
            if (existing != null && existing.isActive) {
                if (!manual || activeManual) {
                    return@withContext runCatching { existing.await() }.getOrDefault(false)
                }
                // Let a manual tap supersede an in-flight background/scheduled rotation.
                cancelRotation()
            }
            val cfg = config
            if (cfg.sources.isEmpty()) {
                lastError = "No wallpaper sources enabled"
                return@withContext false
            }
            if (manual) retryAfterMs = 0L
            val generation = ++activeGeneration
            val job =
                scope.async(start = CoroutineStart.LAZY) {
                    runRotation(cfg, manual, generation)
                }
            activeJob = job
            activeManual = manual
            rotating = true
            lastError = null
            job.start()
            try {
                job.await()
            } catch (e: CancellationException) {
                if (!manual && activeJob === job) cancelRotation()
                throw e
            }
        }

    private fun cancelRotation() {
        activeGeneration++
        val job = activeJob
        activeJob = null
        activeManual = false
        rotating = false
        job?.cancel()
    }

    private suspend fun runRotation(
        cfg: WallpaperConfig,
        manual: Boolean,
        generation: Long,
    ): Boolean {
        var succeeded = false
        try {
            val now = System.currentTimeMillis()
            val onWifi = isOnWifi()
            val eligible =
                cfg.sources.filter { src ->
                    manual || !cfg.wifiOnly || !cfg.isNetworkSource(src) || onWifi
                }
            val (ordered, nextRr) =
                orderWallpaperSources(
                    sources = eligible,
                    strategy = cfg.strategy,
                    weights = cfg::weightOf,
                    roundRobinIndex = persisted.roundRobinIndex,
                )
            val attemptOrder = prioritizeReadySources(ordered, sourceCooldownUntil, now)
            val historySet = persisted.history.toSet()
            val screen = context.resources.displayMetrics
            val (targetW, targetH) = WallpaperIO.targetDimensions(screen.widthPixels, screen.heightPixels)

            var result: WallpaperFetchResult? = null
            var failure: Exception? = null
            val sourceBudgetMs = maxOf(cfg.timeoutSeconds * 1000L, 6_000L)
            for (src in attemptOrder) {
                if (generation != activeGeneration) return false
                val sourceControl = FetchControl()
                try {
                    result =
                        runBlockingCancellable(sourceControl, sourceBudgetMs) {
                            fetchFromSource(src, cfg, historySet, targetW, targetH, sourceControl)
                        }
                    sourceCooldownUntil.remove(src)
                    break
                } catch (e: TimeoutCancellationException) {
                    if (!currentCoroutineContext().isActive || generation != activeGeneration) throw e
                    Log.w(TAG, "source $src timed out")
                    if (cfg.isNetworkSource(src)) {
                        sourceCooldownUntil[src] = System.currentTimeMillis() + SOURCE_COOLDOWN_MS
                    }
                    failure = SocketTimeoutException("Timed out fetching from $src")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "source $src failed: ${e.message}")
                    if (cfg.isNetworkSource(src)) {
                        sourceCooldownUntil[src] = System.currentTimeMillis() + SOURCE_COOLDOWN_MS
                    }
                    failure = e
                }
            }
            if (result == null && generation == activeGeneration) {
                val avoid = setOfNotNull(persisted.active?.path)
                val cached = withContext(Dispatchers.IO) { WallpaperIO.pickCachedFallback(imagesDir, avoid) }
                if (cached != null) {
                    result =
                        WallpaperFetchResult(
                            source = cached.parentFile?.name ?: "cache",
                            itemKey = "cache:${cached.name}",
                            file = cached,
                            title = cached.nameWithoutExtension,
                        )
                }
            }

            if (generation != activeGeneration) return false
            val picked = result
            if (picked == null) {
                lastError = failure?.message ?: "Could not fetch a wallpaper"
                return false
            }

            withContext(Dispatchers.IO) {
                val keep = setOf(picked.file.absolutePath, runCatching { picked.file.canonicalPath }.getOrDefault(picked.file.absolutePath))
                WallpaperIO.pruneImageCache(imagesDir, cfg.cacheMaxImages, keep)
            }
            if (generation != activeGeneration) return false

            val appliedAt = System.currentTimeMillis()
            val meta =
                WallpaperMeta(
                    path = picked.file.absolutePath,
                    source = picked.source,
                    itemKey = picked.itemKey,
                    title = picked.title,
                    attribution = picked.attribution,
                    collection = picked.collection,
                    updatedAt = appliedAt,
                )
            val nextHistory = appendWallpaperHistory(persisted.history, picked.itemKey, cfg.historySize)
            persisted =
                WallpaperState(
                    active = meta,
                    lastRotatedAt = appliedAt,
                    history = nextHistory,
                    roundRobinIndex = nextRr,
                )
            active = meta
            lastRotatedAt = appliedAt
            retryAfterMs = 0L
            writeState(stateFile, persisted)
            themes.applyRotatedBackground(picked.file)
            if (cfg.systemSync != SystemWallpaperSync.Off && generation == activeGeneration) {
                withContext(Dispatchers.IO) {
                    syncSystemWallpaper(picked.file, cfg.systemSync)
                }
            }
            succeeded = true
            return true
        } finally {
            if (generation == activeGeneration) {
                activeJob = null
                activeManual = false
                rotating = false
                if (succeeded) restartForegroundTimer()
            }
        }
    }

    private suspend fun <T> runBlockingCancellable(
        control: FetchControl,
        timeoutMs: Long,
        block: () -> T,
    ): T =
        withTimeout(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val future =
                    ioExecutor.submit {
                        try {
                            val value = block()
                            if (cont.isActive) cont.resume(value)
                        } catch (t: Throwable) {
                            if (cont.isActive) cont.resumeWithException(t)
                        }
                    }
                cont.invokeOnCancellation {
                    control.cancel()
                    future.cancel(true)
                }
            }
        }

    private fun fetchFromSource(
        source: String,
        cfg: WallpaperConfig,
        history: Set<String>,
        targetW: Int,
        targetH: Int,
        control: FetchControl,
    ): WallpaperFetchResult {
        val catalogCache = WallpaperCatalogCache(catalogsDir)
        val timeoutMs = cfg.timeoutSeconds * 1000
        return when (source) {
            WallpaperConfig.SOURCE_BING ->
                BingWallpaperProvider(cfg.bing, catalogCache, File(imagesDir, source), timeoutMs).fetch(history, control = control)
            WallpaperConfig.SOURCE_CHROME ->
                ChromeNtpWallpaperProvider(cfg.chrome, catalogCache, File(imagesDir, source), timeoutMs).fetch(targetW, targetH, history, control = control)
            WallpaperConfig.SOURCE_EARTHVIEW ->
                EarthViewWallpaperProvider(cfg.earthview, catalogCache, File(imagesDir, source), timeoutMs).fetch(history, control = control)
            WallpaperConfig.SOURCE_LOCAL ->
                LocalFolderWallpaperProvider(context, cfg.local, File(imagesDir, source)).fetch(history, control = control)
            WallpaperConfig.SOURCE_CUSTOM ->
                CustomUrlWallpaperProvider(cfg.custom, File(imagesDir, source), timeoutMs).fetch(control = control)
            WallpaperConfig.SOURCE_THEME ->
                ThemeWallpaperProvider { themes.current }.fetch(history)
            else -> throw IllegalArgumentException("Unknown wallpaper source: $source")
        }
    }

    private fun syncSystemWallpaper(
        file: File,
        mode: SystemWallpaperSync,
    ) {
        runCatching {
            val wm = WallpaperManager.getInstance(context)
            val liveActive = wm.wallpaperInfo?.packageName == context.packageName
            val flags =
                when (mode) {
                    SystemWallpaperSync.Off -> return
                    SystemWallpaperSync.Lock -> WallpaperManager.FLAG_LOCK
                    SystemWallpaperSync.Both ->
                        if (liveActive) {
                            WallpaperManager.FLAG_LOCK
                        } else {
                            WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                        }
                }
            val dm = context.resources.displayMetrics
            val targetW = dm.widthPixels.coerceAtLeast(720)
            val targetH = dm.heightPixels.coerceAtLeast(1280)
            val decoded =
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val scale = maxOf(targetW.toFloat() / w, targetH.toFloat() / h)
                    if (scale < 1f) {
                        decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            val cropped = cropForWallpaper(decoded, targetW, targetH)
            try {
                wm.setBitmap(cropped, null, true, flags)
            } finally {
                if (cropped !== decoded) cropped.recycle()
                decoded.recycle()
            }
        }.onFailure { Log.w(TAG, "cannot sync system wallpaper", it) }
    }

    private fun cropForWallpaper(
        src: Bitmap,
        targetW: Int,
        targetH: Int,
    ): Bitmap {
        val rect = wallpaperCrop(src.width, src.height, targetW, targetH, 0.5f)
        val out = createBitmap(targetW, targetH)
        Canvas(out).drawBitmap(src, rect, Rect(0, 0, targetW, targetH), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun isOnWifi(): Boolean =
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        }.getOrDefault(false)

    private fun restartForegroundTimer(checkImmediately: Boolean = false) {
        timerJob?.cancel()
        timerJob = null
        val cfg = config
        if (!homeVisible || !cfg.enabled) return
        timerJob =
            scope.launch {
                if (checkImmediately) checkDue()
                while (isActive && homeVisible && config.enabled) {
                    val waitMs =
                        nextForegroundWaitMs(
                            intervalMinutes = config.intervalMinutes,
                            lastRotatedAt = persisted.lastRotatedAt,
                            retryAfterMs = retryAfterMs,
                            nowMs = System.currentTimeMillis(),
                        )
                    delay(waitMs)
                    checkDue()
                }
            }
    }

    private fun rescheduleJob() {
        runCatching {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val cfg = config
            if (!cfg.enabled || cfg.sources.isEmpty()) {
                scheduler.cancel(JOB_ID)
                return
            }
            val periodMs = maxOf(cfg.intervalMinutes.toLong() * 60_000L, 15 * 60_000L)
            val needsNet = cfg.sources.all { cfg.isNetworkSource(it) }
            val netType =
                when {
                    !needsNet -> JobInfo.NETWORK_TYPE_NONE
                    cfg.wifiOnly -> JobInfo.NETWORK_TYPE_UNMETERED
                    else -> JobInfo.NETWORK_TYPE_ANY
                }
            val existing = scheduler.getPendingJob(JOB_ID)
            val existingNet = existing?.extras?.getInt(EXTRA_NET_TYPE, -1)
            if (!wallpaperJobNeedsSchedule(existing?.intervalMillis, existingNet, periodMs, netType)) {
                return
            }
            val extras = PersistableBundle().apply { putInt(EXTRA_NET_TYPE, netType) }
            val info =
                JobInfo
                    .Builder(JOB_ID, ComponentName(context, WallpaperJobService::class.java))
                    .setPeriodic(periodMs)
                    .setRequiredNetworkType(netType)
                    .setExtras(extras)
                    .build()
            scheduler.schedule(info)
        }.onFailure { Log.w(TAG, "cannot schedule wallpaper job", it) }
    }

    private fun readConfig(text: String) {
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                synced.readable = false
                synced.setProblems(listOf("${WallpaperFile.FILE} ${e.message}; keeping previous settings until fixed"))
                return
            }
        synced.readable = true
        val oldVer = WallpaperFile.versionOf(parsed)
        WallpaperFile.migrate(parsed)
        val decoded = WallpaperFile.decode(parsed, config)
        table = parsed
        config = decoded.config
        synced.setProblems(decoded.problems)
        if (oldVer < WallpaperFile.VERSION) {
            table = WallpaperFile.encode(table, config)
            synced.save()
        }
    }

    companion object {
        private const val STATE_FILE = "state.json"
        private const val JOB_ID = 0x57414C4C
        private const val EXTRA_NET_TYPE = "net_type"
        private const val SOURCE_COOLDOWN_MS = 10 * 60_000L
        private const val AUTO_RETRY_BACKOFF_MS = 5 * 60_000L

        internal fun readState(file: File): WallpaperState =
            runCatching {
                if (!file.isFile) WallpaperState() else WallpaperState.fromJson(JSONObject(file.readText()))
            }.getOrDefault(WallpaperState())

        internal fun writeState(
            file: File,
            state: WallpaperState,
        ) {
            runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, ".${file.name}.${UUID.randomUUID().toString().take(8)}.tmp")
                try {
                    tmp.writeText(state.toJson().toString(2))
                    if (!tmp.renameTo(file)) {
                        if (file.exists()) file.delete()
                        if (!tmp.renameTo(file)) {
                            tmp.copyTo(file, overwrite = true)
                            tmp.delete()
                        }
                    }
                } finally {
                    tmp.delete()
                }
            }.onFailure { Log.w(TAG, "cannot write wallpaper state", it) }
        }

        /** Active rotated wallpaper file for [ThemeStore.savedSelection] and [OmarchyWallpaperService]. */
        fun activeFile(context: Context): File? {
            val state = readState(File(LauncherData.wallpaperDir(context), STATE_FILE))
            val path = state.active?.path ?: return null
            val file = File(path)
            return file.takeIf { it.isFile }
        }
    }
}
