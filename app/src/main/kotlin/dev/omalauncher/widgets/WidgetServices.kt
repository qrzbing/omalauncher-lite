package dev.omalauncher.widgets

import dev.omalauncher.system.clipboardText
import dev.omalauncher.system.copyText
import dev.omalauncher.system.registerNotExported
import dev.omalauncher.system.shareText
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.ActivityManager
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import dev.omalauncher.BuildConfig
import android.os.Process
import android.net.TrafficStats
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import dev.omalauncher.R
import dev.omalauncher.system.postNotification
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.runtime.SecretBox
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.resume
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.suspendCancellableCoroutine
import dev.omalauncher.net.WebSocket
import dev.omalauncher.net.LocalNetwork
import dev.omalauncher.net.openHttp
import dev.omalauncher.net.pin
import dev.omalauncher.system.openUrl
import dev.omalauncher.system.readUpTo
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.MAX_TEXT
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Col
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Pins
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WidgetError
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.apps.appPhonetics
import dev.omalauncher.apps.launchFlags
import dev.omalauncher.apps.OfferedShortcut
import dev.omalauncher.apps.toneOfIconAt32px
import dev.omalauncher.ui.home.AppHandlers
import dev.omalauncher.ui.home.ShortcutMenu
import dev.omalauncher.ui.home.initials
import dev.omalauncher.ui.home.AppHit
import dev.omalauncher.ui.EmbeddedBrowser
import dev.omalauncher.ui.home.act
import dev.omalauncher.ui.home.actionWords
import dev.omalauncher.ui.home.kind
import dev.omalauncher.ui.home.profileKind
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.home.allApps
import dev.omalauncher.ui.home.appIconOf
import dev.omalauncher.ui.home.open
import dev.omalauncher.ui.home.recentApps
import dev.omalauncher.widgets.runtime.battery
import dev.omalauncher.widgets.runtime.AirPods
import dev.omalauncher.widgets.runtime.Alarm
import dev.omalauncher.widgets.runtime.Media
import dev.omalauncher.widgets.runtime.Modes
import dev.omalauncher.widgets.runtime.Motion
import dev.omalauncher.widgets.runtime.Notifications
import dev.omalauncher.widgets.runtime.HttpResult
import dev.omalauncher.widgets.runtime.PhoneCalls
import dev.omalauncher.widgets.runtime.PhoneSms
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.Sim
import dev.omalauncher.widgets.runtime.SystemPanels
import dev.omalauncher.widgets.runtime.Volume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.omalauncher.widgets.lang.textOrNull

private const val MAX_HTTP_BYTES = 1 shl 20

private const val MAX_WEBSOCKETS = 8

internal const val HTTP_TOO_BIG = "the response is over 1 MB, more than a widget reads"

private const val MAX_REDIRECTS = 5

private val REDIRECTS = setOf(301, 302, 303, 307, 308)

private const val DRAWER_EVERY_MS = 200L

private const val STRIP_APPS = 20

private const val MAX_OFFERED = 64

private const val MAX_FILE_BYTES = 8 shl 20
private const val FILE_FRESH_MS = 24 * 3600_000L
private const val FILE_RETRY_MS = 60_000L
private const val FILE_CACHE_BYTES = 64L shl 20
private const val NOTIFY_CHANNEL = "widgets"

class WidgetServices(
    private val context: Context,
    private val runtime: Runtime,
    private val scope: CoroutineScope,
) : Services {
    val media = Media(context)
    private val notifications = Notifications(context, media, ::profileKind)
    val volume = Volume(context)
    private val alarm = Alarm(context)
    private val modes = Modes(context)
    private val sim = Sim(context)
    private val motion = Motion(context)
    val airpods = AirPods(context, scope)
    val calls = PhoneCalls(context, media)
    val sms = PhoneSms(context)
    private val panels = SystemPanels(context)

    var launcherAction: ((String) -> Unit)? = null

    internal var appHandlers: AppHandlers? = null
    var view: View? = null

    override fun android(name: String): Value =
        when (name) {
            "battery" -> battery(context)
            "power" -> power()
            "device" -> device()
            "system" -> system()
            "network" -> network()
            "media" -> media.value()
            "notifications" -> notifications.value()
            "volume" -> volume.value()
            "alarm" -> alarm.value()
            "modes" -> modes.value()
            "sim" -> sim.value()
            "airpods" -> airpods.value()
            "apps" -> apps()
            "recent" -> recent()
            "drawer" -> drawer()
            "strip" -> strip()
            else -> throw WidgetError("unknown android source $name")
        }

    private val shared = HashMap<String, Flow<Value>?>()

    override fun androidUpdates(name: String): Flow<Value>? =
        shared.getOrPut(name) { updatesOf(name)?.shareIn(scope, SharingStarted.WhileSubscribed(0, 0), replay = 1) }

    private fun updatesOf(name: String): Flow<Value>? =
        when (name) {
            "media" -> media.updates()
            "notifications" -> notifications.updates()
            "volume" -> volume.updates()
            "alarm" -> alarm.updates()
            "modes" -> modes.updates()
            "sim" -> sim.updates()
            "motion" -> motion.updates()
            "location" -> runtime.location.updates()
            "calendar" -> runtime.calendar.updates()
            "calls" -> calls.updates()
            "sms" -> sms.updates()
            "airpods" -> airpods.updates()
            "apps" -> snapshotFlow { apps() }.flowOn(Dispatchers.Default)
            "recent" -> snapshotFlow { recent() }
            "strip" -> snapshotFlow { strip() }
            "drawer" -> snapshotFlow { drawer() }
                .conflate()
                .transform {
                    emit(it)
                    delay(DRAWER_EVERY_MS)
                }
                .flowOn(Dispatchers.Default)
            "battery" ->
                callbackFlow {
                    val receiver = context.registerNotExported(IntentFilter(Intent.ACTION_BATTERY_CHANGED)) { trySend(battery(context)) }
                    awaitClose { context.unregisterReceiver(receiver) }
                }.distinctUntilChanged()
            else -> null
        }

    override fun androidImage(src: String) = media.art(src)

    override fun speechUpdates(owner: Any) = runtime.dictation.updates(owner)

    override fun speech(
        owner: Any,
        word: String,
    ) = runtime.dictation.act(owner, word)
    private fun profileKind(user: UserHandle): String? =
        if (user == Process.myUserHandle()) null else profileKind(context.getSystemService(UserManager::class.java).getSerialNumberForUser(user))

    private fun profileKind(profile: Long?): String? = profile?.let { if (runtime.androidApps.cloned(it)) "clone" else "work" }

    private val appsByPackage by derivedStateOf { runtime.androidApps.apps.groupBy { it.component.packageName } }

    override fun appIcon(pkg: String): ImageBitmap? {
        val apps = runtime.androidApps
        val copies = appsByPackage[pkg.substringBefore('@')] ?: return null
        val app =
            when (pkg.substringAfter('@', "")) {
                "work" -> copies.firstOrNull { it.work }
                "clone" -> copies.firstOrNull { it.clone }
                "" -> copies.firstOrNull { it.profile == null } ?: copies.first()
                else -> null
            } ?: return null
        val key = androidAppKey(app.component, app.profile)
        return if (LauncherStyle.monochromeIcons) apps.masks[key] else apps.icons[key]
    }

    override fun launcherIcon(key: String) =
        offered[key]?.let { (_, s) -> if (LauncherStyle.monochromeIcons) s.mask else s.icon } ?: appIconOf(runtime, key, LauncherStyle.monochromeIcons)

    override fun launcherMask(key: String) = offered[key]?.let { (_, s) -> s.mask } ?: appIconOf(runtime, key, mono = true)

    private val offered = ConcurrentHashMap<String, Pair<ShortcutMenu, OfferedShortcut>>()
    private var offeredCount = 0

    override fun shortcuts(
        key: String,
        done: (Value) -> Unit,
    ) {
        val app = (hitOf(key) as? AppHit.Android)?.app
        val menu = app?.let { appHandlers?.shortcuts?.invoke(it) } ?: return done(Lst(emptyList()))
        scope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { menu.load() }.getOrDefault(emptyList()) }
            if (offered.size > MAX_OFFERED) offered.clear()
            done(
                Lst(
                    list.map { s ->
                        val k = "x:" + offeredCount++
                        offered[k] = menu to s
                        Obj(mapOf("key" to Str(k), "name" to Str(s.label), "icon" to Str("icon:$k")))
                    },
                ),
            )
        }
    }
    override fun browser(
        url: String?,
        js: Boolean,
        zoom: Double,
    ) = EmbeddedBrowser(runtime.input, url, js, zoom)
    private fun device(): Value =
        Obj(
            mapOf(
                "model" to Str(Build.MODEL),
                "maker" to Str(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }),
                "android" to Str(Build.VERSION.RELEASE),
                "sdk" to Num(Build.VERSION.SDK_INT.toDouble()),
                "soc" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
            ),
        )
    private val maxFreq by lazy {
        (0 until java.lang.Runtime.getRuntime().availableProcessors()).mapNotNull { i ->
            runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }.maxOrNull()
    }
    private fun network(): Value {
        fun bytes(v: Long) = if (v == TrafficStats.UNSUPPORTED.toLong()) Null else Num(v.toDouble())
        return Obj(
            mapOf(
                "rx" to bytes(TrafficStats.getTotalRxBytes()),
                "tx" to bytes(TrafficStats.getTotalTxBytes()),
                "mobileRx" to bytes(TrafficStats.getMobileRxBytes()),
                "mobileTx" to bytes(TrafficStats.getMobileTxBytes()),
                "uptime" to Num(SystemClock.elapsedRealtime() / 1000.0),
            ),
        )
    }

    private fun system(): Value {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val data = StatFs(Environment.getDataDirectory().path)
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display?.mode
        fun num(v: Long) = Num(v.toDouble())
        return Obj(
            mapOf(
                "kernel" to Str(System.getProperty("os.version").orEmpty()),
                "uptime" to num(SystemClock.elapsedRealtime() / 1000),
                "memory" to Obj(mapOf("total" to num(memory.totalMem), "used" to num(memory.totalMem - memory.availMem), "available" to num(memory.availMem))),
                "storage" to Obj(mapOf("total" to num(data.totalBytes), "used" to num(data.totalBytes - data.availableBytes), "free" to num(data.availableBytes))),
                "cpu" to
                    Obj(
                        mapOf(
                            "soc" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
                            "maker" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
                            "hardware" to Str(Build.HARDWARE),
                            "cores" to num(java.lang.Runtime.getRuntime().availableProcessors().toLong()),
                            "abi" to Str(Build.SUPPORTED_ABIS.firstOrNull().orEmpty()),
                            "maxMhz" to (maxFreq?.let { num(it / 1000) } ?: Null),
                        ),
                    ),
                "display" to
                    Obj(
                        mapOf(
                            "width" to (mode?.let { num(it.physicalWidth.toLong()) } ?: Null),
                            "height" to (mode?.let { num(it.physicalHeight.toLong()) } ?: Null),
                            "hz" to (mode?.let { Num(Math.round(it.refreshRate).toDouble()) } ?: Null),
                            "dpi" to num(context.resources.displayMetrics.densityDpi.toLong()),
                        ),
                    ),
                "build" to Str(Build.DISPLAY),
                "codename" to Str(Build.DEVICE),
                "patch" to Str(Build.VERSION.SECURITY_PATCH),
                "locale" to Str(java.util.Locale.getDefault().toLanguageTag()),
                "timezone" to Str(java.util.TimeZone.getDefault().id),
                "launcher" to Str(BuildConfig.VERSION_NAME),
                "theme" to (runtime.themes.current?.title?.let(::Str) ?: Null),
                "apps" to num(runtime.androidApps.apps.size.toLong()),
            ),
        )
    }

    private fun apps(): Value =
        Lst(
            runtime.androidApps.apps.take(Builtins.MAX_LIST).map { app ->
                val kind = profileKind(app.profile)
                val usage = "a:" + app.key
                val (pinyin, pinyinInitials) = appPhonetics(app.label)
                Obj(
                    mapOf(
                        "key" to Str(app.key),
                        "name" to Str(app.label),
                        "pinyin" to Str(pinyin),
                        "pinyinInitials" to Str(pinyinInitials),
                        "package" to Str(app.component.packageName),
                        "component" to Str(app.component.flattenToShortString()),
                        "profile" to (kind?.let(::Str) ?: Null),
                        "system" to bool(app.system),
                        "icon" to Str("app:${app.component.packageName}${kind?.let { "@$it" } ?: ""}"),
                        "score" to Num(Math.round(runtime.usage.score(usage) * 10.0) / 10.0),
                        "last" to (runtime.usage.last(usage)?.let { Num((it / 1000).toDouble()) } ?: Null),
                    ),
                )
            },
        )
    private fun recent(): Value =
        Lst(
            recentApps(runtime, Builtins.MAX_LIST).map { hit ->
                Obj(
                    mapOf(
                        "key" to Str(hit.key),
                        "kind" to Str(hit.kind),
                        "name" to Str(hit.label),
                        "icon" to Str("icon:" + hit.key),
                        "score" to Num(Math.round(runtime.usage.score(hit.key) * 10.0) / 10.0),
                        "last" to (runtime.usage.last(hit.key)?.let { Num((it / 1000).toDouble()) } ?: Null),
                    ),
                )
            },
        )
    private fun appValue(
        hit: AppHit,
    ): Value {
        val dot = hit.hasDot
        val tone = appIconOf(runtime, hit.key, false)?.let(::toneOfIconAt32px)
        val (pinyin, pinyinInitials) = appPhonetics(hit.label)
        return Obj(
            mapOf(
                "key" to Str(hit.key),
                "kind" to Str(hit.kind),
                "name" to Str(hit.label),
                "pinyin" to Str(pinyin),
                "pinyinInitials" to Str(pinyinInitials),
                "label" to Str(if (dot) context.getString(R.string.home_app_has_notifications, hit.spoken) else hit.spoken),
                "dot" to bool(dot),
                "icon" to Str("icon:" + hit.key),
                "mask" to Str("mask:" + hit.key),
                "profile" to (hit.profileKind?.let(::Str) ?: Null),
                "alias" to (hit.alias?.let(::Str) ?: Null),
                "paused" to bool(hit.paused(runtime)),
                "hasIcon" to bool(appIconOf(runtime, hit.key, LauncherStyle.monochromeIcons) != null),
                "initials" to Str(initials(hit.label)),
                "actions" to Lst(hit.actionWords().map(::Str)),
                "score" to Num(Math.round(runtime.usage.score(hit.key) * 10.0) / 10.0),
                "last" to (runtime.usage.last(hit.key)?.let { Num((it / 1000).toDouble()) } ?: Null),
                "color" to (tone?.let { Col(null, it.argb) } ?: Null),
                "hue" to (tone?.hue?.let(::Num) ?: Null),
                "light" to (tone?.let { Num(Math.round(it.light * 100) / 100.0) } ?: Null),
            ),
        )
    }

    private fun strip(): Value {
        val apps = if (runtime.appsListed) recentApps(runtime, STRIP_APPS) else emptyList()
        return Obj(
            mapOf(
                "apps" to Lst(apps.map { appValue(it) }),
                "vertical" to bool(runtime.widgets.stripVertical),
                "monochrome" to bool(LauncherStyle.monochromeIcons),
                "bare" to bool(LauncherStyle.bareAppIcons),
                "border" to Col(null, LauncherStyle.tileBorder.toArgb()),
            ),
        )
    }

    private fun drawer(): Value {
        val apps = runtime.androidApps
        val hits =
            runtime.widgets.apps().sortedBy { it.name.lowercase() }.map { AppHit.Owl(it) } +
                apps.shortcuts.filter { !it.work }.map { AppHit.Shortcut(it) } + apps.apps.filter { !it.work }.map { AppHit.Android(it) } +
                apps.shortcuts.filter { it.work }.map { AppHit.Shortcut(it) } + apps.apps.filter { it.work }.map { AppHit.Android(it) }
        val list = hits.take(Builtins.MAX_LIST).map { appValue(it) }
        val work = if (apps.workProfiles.isEmpty()) Null else Obj(mapOf("paused" to bool(apps.workProfiles.any { apps.paused(it) })))
        return Obj(mapOf("apps" to Lst(list), "monochrome" to bool(LauncherStyle.monochromeIcons), "work" to work))
    }
    private fun power(): Value {
        val manager = context.getSystemService(BatteryManager::class.java)
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
        val onBattery = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) == 0
        fun property(id: Int) = manager?.getIntProperty(id)?.takeIf { it != Int.MIN_VALUE }
        fun milli(v: Int) = if (abs(v) < 20_000) v.toDouble() else v / 1000.0
        fun current(id: Int) =
            property(id)?.let(::milli)?.let { if ((charging && it < 0) || (onBattery && it > 0)) -it else it }?.roundToInt()
        val now = current(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }?.let { it / 1000.0 }
        fun charger(name: String) = intent?.getIntExtra(name, 0)?.takeIf { it > 0 && !onBattery }
        val chargeTime = manager?.computeChargeTimeRemaining()?.takeIf { it >= 0 }
        fun num(v: Number?) = v?.let { Num(it.toDouble()) } ?: Null
        return Obj(
            mapOf(
                "current" to num(now),
                "currentAvg" to num(current(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)),
                "watts" to num(if (now != null && voltage != null) Math.round(now * voltage / 10.0) / 100.0 else null),
                "charge" to num(property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }?.let(::milli)?.roundToInt()),
                "chargeTime" to num(chargeTime?.let { it / 1000 }),
                "maxCurrent" to num(charger("max_charging_current")?.let { (it / 1000.0).roundToInt() }),
                "maxVoltage" to num(charger("max_charging_voltage")?.let { Math.round(it / 100_000.0) / 10.0 }),
            ),
        )
    }
    override fun act(
        name: String,
        args: List<Value>,
        done: () -> Unit,
    ) {
        if (args.firstOrNull() == Null) return
        val arg = args.firstOrNull()?.toString().orEmpty()
        when (name) {
            "location" -> return runtime.location.request()
            "calendar" ->
                return when {
                    arg == "request" -> runtime.calendar.request()
                    args.getOrNull(1) == Null -> Unit
                    else -> runtime.calendar.open(args.getOrNull(1))
                }
            "calls" -> {
                if (args.getOrNull(1) == Null) return
                return when (arg) {
                    "request" -> calls.request()
                    "call" -> calls.call(args.getOrNull(1))
                    "open" -> calls.open(args.getOrNull(1))
                    "contact" -> calls.contact(args.getOrNull(1))
                    "delete" -> calls.delete(args.getOrNull(1))
                    "undo" -> calls.undo()
                    else -> Unit
                }
            }
            "sms" -> {
                if (args.getOrNull(1) == Null) return
                return when (arg) {
                    "request" -> sms.request()
                    "send" -> sms.send(args.getOrNull(1), args.getOrNull(2))
                    "open" -> sms.open(args.getOrNull(1))
                    else -> Unit
                }
            }
        }
        when (name) {
            "url" -> if (!context.openUrl(arg)) Toast.makeText(context, context.getString(R.string.widgets_no_app_opens, arg), Toast.LENGTH_SHORT).show()
            "launcher" -> launcherAction?.invoke(arg)
            "media" -> media.control(arg, args.getOrNull(1))
            "volume" -> volume.control(args[0], args.getOrNull(1).textOrNull())
            "notification" -> notifications.control(arg, args.getOrNull(1).textOrNull(), args.getOrNull(2))
            "settings" -> panels.open(arg, media.playingPackage())
            "androidApp" -> openAndroidApp(arg)
            "copy" -> copy(arg)
            "notify" -> notify(arg, args.getOrNull(1).textOrNull())
            "torch" -> modes.torch(args[0])
            "airpods" -> airpods.control(arg, args.getOrNull(1))
            "dnd" ->
                when {
                    !media.granted -> media.openAccessSettings()
                    !modes.dnd(args[0]) { panels.open("dnd") } -> {
                        media.reconnect()
                        panels.open("dnd")
                    }
                }
            "share" -> share(arg)
            "haptic" ->
                view?.performHapticFeedback(
                    when (args.firstOrNull().textOrNull()) {
                        "light" -> HapticFeedbackConstants.CLOCK_TICK
                        "strong" -> HapticFeedbackConstants.LONG_PRESS
                        else -> HapticFeedbackConstants.VIRTUAL_KEY
                    },
                )
            "open" -> openApp(arg)
            "appAction" -> args.getOrNull(1).textOrNull()?.let { appAction(arg, it) }
            "workApps" -> workApps(arg)
        }
        scope.launch {
            delay(500)
            done()
        }
    }

    override suspend fun http(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray?,
        method: String,
        pin: String?,
    ): HttpResult =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://") && !url.startsWith("http://")) return@withContext HttpResult("", "not an http(s) URL: $url", -1)
            val pinned =
                pin?.let {
                    if (!url.startsWith("https://")) return@withContext HttpResult("", "pin: needs an https:// URL: $url", -1)
                    Pins.normalize(it) ?: return@withContext HttpResult("", "pin: isn't a SHA-256 (64 hex digits): $it", -1)
                }
            try {
                var target = URL(url)
                var sendMethod = if (body != null) method else "GET"
                var sendBody = body
                repeat(MAX_REDIRECTS + 1) {
                    val connection = openHttp(target.toString(), timeoutSeconds * 1000, timeoutSeconds * 1000)
                    try {
                        connection.instanceFollowRedirects = false
                        if (pinned != null) (connection as HttpsURLConnection).pin(pinned)
                        connection.setRequestProperty("User-Agent", "omalauncher-widgets")
                        if (origin(target) == origin(URL(url))) headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
                        connection.requestMethod = sendMethod
                        if (sendBody != null && (sendMethod != "DELETE" || sendBody.isNotEmpty())) {
                            connection.doOutput = true
                            connection.setFixedLengthStreamingMode(sendBody.size)
                            connection.outputStream.use { it.write(sendBody) }
                        }
                        val code = connection.responseCode
                        val location = connection.getHeaderField("Location")
                        if (code in REDIRECTS && location != null) {
                            if (pinned != null) return@withContext HttpResult("", "a pinned request was redirected (to $location), not followed", -1)
                            val next = redirect(code, target, URL(target, location), sendMethod, sendBody)
                            target = next.url
                            sendMethod = next.method
                            sendBody = next.body
                            return@repeat
                        }
                        val stream = if (code >= 400) connection.errorStream else connection.inputStream
                        val bytes = stream?.use { it.readUpTo(MAX_HTTP_BYTES + 1) } ?: ByteArray(0)
                        if (bytes.size > MAX_HTTP_BYTES) return@withContext HttpResult("", HTTP_TOO_BIG, -1)
                        val text = String(bytes, Charsets.UTF_8)
                        return@withContext if (code in 200..299) HttpResult(text.trimEnd(), "", code) else HttpResult(text.trimEnd(), connection.responseMessage.orEmpty(), code)
                    } finally {
                        connection.disconnect()
                    }
                }
                HttpResult("", "too many redirects", -1)
            } catch (e: IOException) {
                HttpResult("", listOfNotNull(e.message ?: e.toString(), LocalNetwork.hint(context, url)).joinToString("; "), -1)
            } catch (e: IllegalArgumentException) {
                HttpResult("", "a header can't be sent: ${e.message ?: e}", -1)
            }
        }

    override suspend fun webSocket(
        url: String,
        headers: Map<String, String>,
        pin: String?,
        opened: ((String) -> Boolean) -> Unit,
        onText: (String) -> Unit,
        onBinary: () -> Unit,
    ) {
        val pinned = pin?.let { Pins.normalize(it) ?: throw IOException("pin: isn't a SHA-256 (64 hex digits): $it") }
        if (webSockets.incrementAndGet() > MAX_WEBSOCKETS) {
            webSockets.decrementAndGet()
            throw IOException("over $MAX_WEBSOCKETS WebSockets are open at once on the pages around this one")
        }
        try {
            connectWebSocket(url, headers, pinned, opened, onText, onBinary)
        } catch (e: IOException) {
            throw withContext(Dispatchers.IO) { LocalNetwork.hint(context, url) }?.let { IOException("${e.message}; $it", e) } ?: e
        } finally {
            webSockets.decrementAndGet()
        }
    }

    private val webSockets = AtomicInteger()

    private suspend fun connectWebSocket(
        url: String,
        headers: Map<String, String>,
        pinned: String?,
        opened: ((String) -> Boolean) -> Unit,
        onText: (String) -> Unit,
        onBinary: () -> Unit,
    ) {
        val socket = AtomicReference<WebSocket?>()
        val gone = AtomicBoolean()
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                gone.set(true)
                socket.get()?.close(1001)
            }
            thread(name = "owl-ws", isDaemon = true) {
                try {
                    val ws = WebSocket.connect(url, headers, pinned)
                    socket.set(ws)
                    if (gone.get()) return@thread ws.cancel()
                    opened(ws::send)
                    val closed = ws.listen(onText) { onBinary() }
                    if (closed.code !in setOf(1000, 1001, 1005)) {
                        throw IOException("the server closed it with ${closed.code}" + closed.reason.ifEmpty { null }?.let { ": $it" }.orEmpty())
                    }
                    cont.resume(Unit)
                } catch (e: Exception) {
                    cont.resumeWithException(e as? IOException ?: IOException(e.message ?: e.toString(), e))
                }
            }
        }
    }

    override fun seal(plain: ByteArray) = SecretBox.seal(plain)

    override fun unseal(sealed: ByteArray) = SecretBox.unseal(sealed)

    private val fileCache by lazy { File(context.cacheDir, "owl-files") }

    private val fileLocks = ConcurrentHashMap<String, Mutex>()

    private val fileFailed = ConcurrentHashMap<String, Long>()

    override suspend fun remoteFile(url: String): File? {
        if (!url.startsWith("https://")) return null
        return fileLocks.getOrPut(url) { Mutex() }.withLock {
            withContext(Dispatchers.IO) {
                val file = File(fileCache, sha256Hex(url.toByteArray()))
                val kept = file.takeIf { it.isFile }
                if (kept != null && System.currentTimeMillis() - kept.lastModified() < FILE_FRESH_MS) return@withContext kept
                val failed = fileFailed[url]
                if (failed != null && SystemClock.elapsedRealtime() - failed < FILE_RETRY_MS) return@withContext kept
                val bytes = runCatching { download(url) }.getOrNull()
                if (bytes == null) {
                    fileFailed[url] = SystemClock.elapsedRealtime()
                    return@withContext kept
                }
                fileFailed.remove(url)
                runCatching {
                    writeAtomically(file, bytes)
                    pruneFiles()
                    file
                }.getOrNull()
            }
        }
    }

    private fun download(url: String): ByteArray? {
        val connection = openHttp(url, readTimeout = 20_000)
        try {
            connection.setRequestProperty("User-Agent", "omalauncher-widgets")
            if (connection.responseCode !in 200..299) return null
            return connection.inputStream.use { it.readUpTo(MAX_FILE_BYTES + 1) }.takeIf { it.size <= MAX_FILE_BYTES }
        } finally {
            connection.disconnect()
        }
    }

    private fun pruneFiles() {
        val files = fileCache.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= FILE_CACHE_BYTES) break
            total -= f.length()
            f.delete()
        }
    }

    private val players = HashMap<Any, MediaPlayer>()
    private val soundAttributes by lazy {
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
    private val soundFocus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(soundAttributes).build()
    }

    override fun sound(
        owner: Any,
        file: File?,
        bytes: ByteArray?,
        failed: (String) -> Unit,
    ) {
        scope.launch(Dispatchers.Main) {
            val audio = context.getSystemService(AudioManager::class.java)
            fun release(p: MediaPlayer) {
                if (players[owner] === p) players.remove(owner)
                p.release()
                if (players.isEmpty()) audio.abandonAudioFocusRequest(soundFocus)
            }
            players[owner]?.let(::release)
            if (file == null && bytes == null) return@launch
            val p = MediaPlayer()
            try {
                p.setAudioAttributes(soundAttributes)
                if (file != null) p.setDataSource(file.path) else p.setDataSource(BytesSource(bytes!!))
                p.setOnPreparedListener {
                    if (players[owner] !== it) return@setOnPreparedListener
                    audio.requestAudioFocus(soundFocus)
                    it.start()
                }
                p.setOnCompletionListener(::release)
                p.setOnErrorListener { mp, what, _ ->
                    failed("not a sound Android can play (error $what)")
                    release(mp)
                    true
                }
                players[owner] = p
                p.prepareAsync()
            } catch (e: Exception) {
                failed(e.message ?: e.toString())
                release(p)
            }
        }
    }

    private fun openAndroidApp(arg: String) {
        val apps = runtime.androidApps
        val app = apps.apps.firstOrNull { it.key == arg } ?: apps.apps.firstOrNull { it.component.packageName == arg && it.profile == null }
        if (app != null) {
            runtime.usage.record("a:" + app.key)
            apps.open(app)
            return
        }
        context.packageManager.getLaunchIntentForPackage(arg)?.let {
            it.component?.let { component ->
                apps.open(component, null)
                return
            }
            apps.launchContext().startActivity(it.addFlags(launchFlags(LauncherStyle.appAnimation)), apps.openAnimation.options(LauncherStyle.appAnimation))
        }
    }

    private fun openApp(key: String) {
        offered[key]?.let { (menu, s) -> return menu.open(s) }
        val hit = hitOf(key) ?: return
        appHandlers?.launch?.invoke(hit) ?: hit.open(runtime)
    }

    private fun appAction(
        word: String,
        key: String,
    ) {
        val handlers = appHandlers ?: return
        offered[key]?.let { (menu, s) ->
            if (word == "pin") menu.pin(s)
            return
        }
        hitOf(key)?.act(word, handlers)
    }
    private fun hitOf(key: String): AppHit? {
        val apps = allApps(runtime)
        return apps.firstOrNull { it.key == key } ?: apps.firstOrNull { it.key == "a:$key" }
    }

    private fun workApps(word: String) {
        val apps = runtime.androidApps
        if (apps.workProfiles.isEmpty()) return
        apps.pauseWork(
            when (word) {
                "pause" -> true
                "resume" -> false
                else -> apps.workProfiles.none { apps.paused(it) }
            },
        )
    }
    override fun clipboardText(): String = context.clipboardText(MAX_TEXT)

    private fun copy(text: String) {
        context.copyText("widget", text)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.widgets_copied, Toast.LENGTH_SHORT).show()
    }

    private fun share(text: String) {
        context.shareText(text)
    }

    private fun notify(
        title: String,
        text: String?,
    ) {
        if (!context.postNotification(NOTIFY_CHANNEL, context.getString(R.string.widgets_notify_channel), title, text)) {
            Log.w("widgets", "notify: notifications are off for the launcher")
        }
    }
}

internal class Redirect(
    val url: URL,
    val method: String,
    val body: ByteArray?,
)
internal fun origin(u: URL) = Triple(u.protocol, u.host.lowercase(), if (u.port == -1) u.defaultPort else u.port)
internal fun redirect(
    code: Int,
    from: URL,
    to: URL,
    method: String,
    body: ByteArray?,
): Redirect {
    if (to.protocol != "https" && to.protocol != "http") throw IOException("redirected to a URL that isn't http(s), not followed")
    if (from.protocol == "https" && to.protocol == "http") throw IOException("redirected from https to http (${to.host}), not followed")
    if (code == 303 || (code == 301 || code == 302) && method == "POST") return Redirect(to, "GET", null)
    if (body != null && body.isNotEmpty() && origin(to) != origin(from)) throw IOException("redirected to another server (${to.host}), which would get the request's body: not followed")
    return Redirect(to, method, body)
}

private class BytesSource(
    private val bytes: ByteArray,
) : MediaDataSource() {
    override fun getSize() = bytes.size.toLong()

    override fun readAt(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        size: Int,
    ): Int {
        if (position >= bytes.size) return -1
        val n = minOf(size, bytes.size - position.toInt())
        System.arraycopy(bytes, position.toInt(), buffer, offset, n)
        return n
    }

    override fun close() {}
}
