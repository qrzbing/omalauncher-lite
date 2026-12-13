package dev.omalauncher.widgets.runtime

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

data class LiveTileKey(
    val packageName: String,
    val profile: Long?,
)

data class LiveNotification(
    val key: String,
    val packageName: String,
    val profile: Long?,
    val title: String,
    val text: String,
    val time: Long,
    val count: Int = 1,
    val avatar: ImageBitmap? = null,
    val live: Boolean = true,
)

data class LiveTileFeed(
    val activeCount: Int = 0,
    val active: List<LiveNotification> = emptyList(),
    val recent: List<LiveNotification> = emptyList(),
)

/**
 * Pure notification table for universal Windows Phone style Live Tiles.
 * Tracks active notifications per (package, profile) and keeps a bounded
 * history of recent notifications so cleared items can optionally remain visible.
 */
internal class LiveTileTable(
    private val maxRecentPerApp: Int = MAX_RECENT_PER_APP,
) {
    private val active = LinkedHashMap<String, LiveNotification>()
    private val recent = LinkedHashMap<LiveTileKey, ArrayDeque<LiveNotification>>()

    fun replaceActive(items: List<LiveNotification>) {
        active.clear()
        for (item in items) {
            active[item.key] = item
            recordRecent(item)
        }
    }

    fun post(item: LiveNotification) {
        active[item.key] = item
        recordRecent(item)
    }

    fun remove(key: String) {
        active.remove(key)
    }

    fun clearActive() {
        active.clear()
    }

    fun clearRecent(owner: LiveTileKey) {
        recent.remove(owner)
    }

    private fun recordRecent(item: LiveNotification) {
        val owner = LiveTileKey(item.packageName, item.profile)
        val queue = recent.getOrPut(owner) { ArrayDeque() }
        val existing = queue.firstOrNull { it.key == item.key || (it.title == item.title && item.title.isNotBlank()) }
        val mergedAvatar = item.avatar ?: existing?.avatar
        queue.removeAll { it.key == item.key || (it.title == item.title && item.title.isNotBlank()) }
        queue.addFirst(item.copy(avatar = mergedAvatar, live = false))
        while (queue.size > maxRecentPerApp) queue.removeLast()
    }

    fun snapshot(): Map<LiveTileKey, LiveTileFeed> {
        val byOwner = LinkedHashMap<LiveTileKey, MutableList<LiveNotification>>()
        for (item in active.values) {
            byOwner.getOrPut(LiveTileKey(item.packageName, item.profile)) { ArrayList() }.add(item)
        }
        val owners = LinkedHashSet<LiveTileKey>(byOwner.keys.size + recent.size)
        owners.addAll(byOwner.keys)
        owners.addAll(recent.keys)

        val out = LinkedHashMap<LiveTileKey, LiveTileFeed>(owners.size)
        for (owner in owners) {
            val activeList = byOwner[owner]?.sortedByDescending { it.time }.orEmpty()
            val totalCount = activeList.sumOf { it.count.coerceAtLeast(1) }
            val recentList = recent[owner]?.toList().orEmpty()
            if (activeList.isNotEmpty() || recentList.isNotEmpty()) {
                out[owner] = LiveTileFeed(activeCount = totalCount, active = activeList, recent = recentList)
            }
        }
        return out
    }

    companion object {
        const val MAX_RECENT_PER_APP = 6
    }
}

/**
 * Extracts message count from standard [Notification.number] and common collapsed
 * notification prefixes used by chat apps (e.g. "[3条] 张三: ...", "2个联系人发来5条消息").
 */
internal fun extractLiveNotificationCount(
    number: Int,
    title: String,
    text: String,
): Int {
    var best = if (number > 1) number else 1
    LEADING_COUNT_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { n ->
        if (n in 2..999) best = max(best, n)
    }
    SUMMARY_COUNT_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { n ->
        if (n in 2..999) best = max(best, n)
    }
    TITLE_COUNT_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { n ->
        if (n in 2..999) best = max(best, n)
    }
    return best
}

/** Strips redundant leading "[3条] " style counters since the tile shows the count next to the icon. */
internal fun cleanLiveNotificationText(text: String): String =
    text.replaceFirst(LEADING_COUNT_STRIP_REGEX, "").trim()

private val LEADING_COUNT_REGEX = Regex("^\\s*[\\[【(（](\\d{1,3})\\s*(?:条|條|msgs?|messages?)[\\]】)）]")
private val LEADING_COUNT_STRIP_REGEX = Regex("^\\s*[\\[【(（]\\d{1,3}\\s*(?:条|條|msgs?|messages?)[\\]】)）]\\s*")
private val SUMMARY_COUNT_REGEX = Regex("(\\d{1,3})\\s*(?:条新消息|条未读|條新訊息|條未讀|new messages?|unread messages?)", RegexOption.IGNORE_CASE)
private val TITLE_COUNT_REGEX = Regex("[（(](\\d{1,3})\\s*(?:条|條)[)）]\\s*$")

/**
 * Tracks universal Live Tile notifications for all pinned Android apps via [MediaListener].
 */
object LiveTileNotifications {
    private val worker =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Default.limitedParallelism(1) +
                CoroutineExceptionHandler { _, e -> Log.w("widgets", "live tile notifications", e) },
        )

    private val table = LiveTileTable()

    private var current by mutableStateOf<Map<LiveTileKey, LiveTileFeed>>(emptyMap())

    fun feed(
        packageName: String,
        profile: Long?,
    ): LiveTileFeed? = current[LiveTileKey(packageName, profile)]

    fun clearRecent(
        packageName: String,
        profile: Long?,
    ) = update {
        table.clearRecent(LiveTileKey(packageName, profile))
    }

    fun connected(listener: NotificationListenerService) =
        update {
            val active = runCatching { listener.activeNotifications }.getOrNull().orEmpty()
            val parsed = active.mapNotNull { parse(listener, it) }
            table.replaceActive(parsed)
        }

    fun posted(
        listener: Context,
        sbn: StatusBarNotification,
    ) = update {
        val parsed = parse(listener, sbn)
        if (parsed != null) table.post(parsed) else table.remove(sbn.key)
    }

    fun removed(key: String) = update { table.remove(key) }

    fun disconnected() = update { table.clearActive() }

    /** Opens an active notification directly; returns false if it is no longer active or has no intent. */
    fun open(
        context: Context,
        key: String,
    ): Boolean {
        val listener = MediaListener.connected ?: return false
        val sbn = runCatching { listener.getActiveNotifications(arrayOf(key)) }.getOrNull()?.firstOrNull() ?: return false
        val intent = sbn.notification.contentIntent ?: return false
        val options =
            if (Build.VERSION.SDK_INT >= 34) {
                @Suppress("DEPRECATION")
                ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle()
            } else {
                null
            }
        val sent = runCatching { intent.send(context, 0, null, null, null, null, options) }.isSuccess
        if (sent && sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) {
            try {
                listener.cancelNotification(sbn.key)
            } catch (_: RuntimeException) {
            }
        }
        return sent
    }

    private fun update(change: () -> Unit) {
        worker.launch {
            change()
            current = table.snapshot()
        }
    }

    private fun parse(
        context: Context,
        sbn: StatusBarNotification,
    ): LiveNotification? {
        val n = sbn.notification
        val hidden = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY
        if (n.flags and hidden != 0) return null
        val extras = n.extras ?: Bundle.EMPTY
        val rawTitle = runCatching { extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() }.getOrNull().orEmpty().trim()
        val rawText =
            runCatching {
                extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                    ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            }.getOrNull().orEmpty().trim()
        if (rawTitle.isEmpty() && rawText.isEmpty()) return null

        val count = extractLiveNotificationCount(n.number, rawTitle, rawText)
        val cleanedText = cleanLiveNotificationText(rawText)
        val avatar = extractAvatar(context, n, extras)
        return LiveNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            profile = profileOf(context, sbn.user),
            title = rawTitle,
            text = cleanedText,
            time = sbn.postTime,
            count = count,
            avatar = avatar,
            live = true,
        )
    }

    /**
     * Universally extracts sender/content artwork from any Android notification:
     * 1. MessagingStyle latest message sender Person icon
     * 2. Notification largeIcon (chat avatars, album art, thumbnails)
     * 3. BigPictureStyle picture
     */
    private fun extractAvatar(
        context: Context,
        notification: Notification,
        extras: Bundle,
    ): ImageBitmap? {
        messagingPersonIcon(extras)?.let { iconToBitmap(context, it)?.let { bmp -> return bmp } }
        runCatching { notification.getLargeIcon() }.getOrNull()?.let { iconToBitmap(context, it)?.let { bmp -> return bmp } }
        @Suppress("DEPRECATION")
        runCatching { extras.getParcelable<Bitmap>(Notification.EXTRA_LARGE_ICON) }.getOrNull()?.let {
            return scaleBitmap(it)?.asImageBitmap()
        }
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { extras.getParcelable(Notification.EXTRA_PICTURE_ICON, Icon::class.java) }.getOrNull()?.let {
                iconToBitmap(context, it)?.let { bmp -> return bmp }
            }
        } else if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            runCatching { extras.getParcelable<Icon>(Notification.EXTRA_PICTURE_ICON) }.getOrNull()?.let {
                iconToBitmap(context, it)?.let { bmp -> return bmp }
            }
        }
        @Suppress("DEPRECATION")
        runCatching { extras.getParcelable<Bitmap>(Notification.EXTRA_PICTURE) }.getOrNull()?.let {
            return scaleBitmap(it)?.asImageBitmap()
        }
        return null
    }

    private fun messagingPersonIcon(extras: Bundle): Icon? {
        if (Build.VERSION.SDK_INT < 30) return null
        val raw =
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                }
            }.getOrNull() ?: return null
        val messages = runCatching { Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw) }.getOrNull().orEmpty()
        for (msg in messages.asReversed()) {
            val icon = runCatching { msg.senderPerson?.icon }.getOrNull()
            if (icon != null) return icon
        }
        return null
    }

    private fun iconToBitmap(
        context: Context,
        icon: Icon,
    ): ImageBitmap? {
        val drawable = runCatching { icon.loadDrawable(context) }.getOrNull() ?: return null
        return drawableToBitmap(drawable)?.asImageBitmap()
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap? {
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            return scaleBitmap(drawable.bitmap)
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: MAX_AVATAR_PX
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: MAX_AVATAR_PX
        val scale = minOf(1f, MAX_AVATAR_PX.toFloat() / max(w, h))
        val tw = (w * scale).roundToInt().coerceAtLeast(1)
        val th = (h * scale).roundToInt().coerceAtLeast(1)
        return runCatching {
            val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            drawable.setBounds(0, 0, tw, th)
            drawable.draw(canvas)
            out
        }.getOrNull()
    }

    private fun scaleBitmap(src: Bitmap): Bitmap? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        val longest = max(src.width, src.height)
        if (longest <= MAX_AVATAR_PX) return src.copy(Bitmap.Config.ARGB_8888, false)
        val scale = MAX_AVATAR_PX.toFloat() / longest
        val tw = (src.width * scale).roundToInt().coerceAtLeast(1)
        val th = (src.height * scale).roundToInt().coerceAtLeast(1)
        return runCatching { Bitmap.createScaledBitmap(src, tw, th, true) }.getOrNull()
    }

    private fun profileOf(
        context: Context,
        user: UserHandle,
    ): Long? = if (user == Process.myUserHandle()) null else context.getSystemService(UserManager::class.java).getSerialNumberForUser(user)

    private const val MAX_AVATAR_PX = 160
}
