package dev.omalauncher.widgets.runtime

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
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

    fun active(key: String): LiveNotification? = active[key]

    fun replaceActive(items: List<LiveNotification>): Boolean {
        val before = active.values.toList()
        if (before.size == items.size && before.indices.all { sameNotification(before[it], items[it]) }) {
            return false
        }
        active.clear()
        for (item in items) {
            active[item.key] = item
            recordRecent(item)
        }
        return true
    }

    fun post(item: LiveNotification): Boolean {
        val existing = active[item.key]
        if (existing != null && sameNotification(existing, item)) return false
        val merged = if (item.avatar == null && existing?.avatar != null) item.copy(avatar = existing.avatar) else item
        active[merged.key] = merged
        recordRecent(merged)
        return true
    }

    fun remove(key: String): Boolean = active.remove(key) != null

    fun clearActive(): Boolean {
        if (active.isEmpty()) return false
        active.clear()
        return true
    }

    fun clearRecent(owner: LiveTileKey): Boolean = recent.remove(owner) != null

    private fun sameNotification(
        a: LiveNotification,
        b: LiveNotification,
    ): Boolean =
        a.key == b.key &&
            a.packageName == b.packageName &&
            a.profile == b.profile &&
            a.title == b.title &&
            a.text == b.text &&
            a.time == b.time &&
            a.count == b.count &&
            a.live == b.live &&
            (a.avatar === b.avatar || (a.avatar != null && b.avatar == null))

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
 * Extracts message count from standard [Notification.number], structured multi-message
 * payloads (`MessagingStyle` / `InboxStyle`), and collapsed notification counters used by
 * chat apps (e.g. "群名(2条新消息)", "[32条] 张三: ...", "2个联系人发来5条消息").
 */
internal fun extractLiveNotificationCount(
    number: Int,
    title: String,
    text: String,
    extraMeta: List<String> = emptyList(),
    extraBody: String = "",
    structuredCount: Int = 0,
): Int {
    var best = max(if (number > 1) number else 1, structuredCount)
    for (body in listOf(text, extraBody)) {
        if (body.isBlank()) continue
        LEADING_COUNT_REGEX.find(body)?.let(::parseMatchedCount)?.let { best = max(best, it) }
        SUMMARY_COUNT_REGEX.find(body)?.let(::parseMatchedCount)?.let { best = max(best, it) }
        SENT_SUMMARY_COUNT_REGEX.find(body)?.let(::parseMatchedCount)?.let { best = max(best, it) }
    }
    for (meta in buildList {
        if (title.isNotBlank()) add(title)
        for (item in extraMeta) if (item.isNotBlank()) add(item)
    }) {
        TITLE_COUNT_REGEX.find(meta)?.let(::parseMatchedCount)?.let { best = max(best, it) }
        LEADING_COUNT_REGEX.find(meta)?.let(::parseMatchedCount)?.let { best = max(best, it) }
        META_COUNT_REGEX.find(meta)?.let(::parseMatchedCount)?.let { best = max(best, it) }
    }
    return best
}

private fun parseMatchedCount(match: MatchResult): Int? {
    val digits = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return null
    val hasPlus = match.groupValues.getOrNull(2) == "+"
    val value = if (hasPlus) max(digits + 1, 100) else digits
    return if (value >= 2) value.coerceAtMost(999) else null
}

/** Strips redundant leading "[3条] " style counters since the tile shows the count next to the icon. */
internal fun cleanLiveNotificationText(text: String): String =
    text.replaceFirst(LEADING_COUNT_STRIP_REGEX, "").trim()

/** Strips redundant trailing "(2条新消息)" / "（7条）" style counters when a title precedes it. */
internal fun cleanLiveNotificationTitle(title: String): String {
    val trimmed = title.trim()
    val stripped = trimmed.replace(TITLE_COUNT_REGEX, "").trim()
    return stripped.ifEmpty { trimmed }
}

private val LEADING_COUNT_REGEX =
    Regex(
        "^\\s*[\\[【(（](\\d{1,4})(\\+?)\\s*(?:条(?:新消息|未读消息|消息|未读)?|條(?:新訊息|未讀訊息|訊息|未讀)?|new messages?|unread messages?|msgs?|messages?)[\\]】)）]",
        RegexOption.IGNORE_CASE,
    )
private val LEADING_COUNT_STRIP_REGEX =
    Regex(
        "^\\s*[\\[【(（]\\d{1,4}\\+?\\s*(?:条(?:新消息|未读消息|消息|未读)?|條(?:新訊息|未讀訊息|訊息|未讀)?|new messages?|unread messages?|msgs?|messages?)[\\]】)）]\\s*",
        RegexOption.IGNORE_CASE,
    )
private val SUMMARY_COUNT_REGEX =
    Regex(
        "(\\d{1,4})(\\+?)\\s*(?:条新消息|条未读消息|条未读|條新訊息|條未讀訊息|條未讀|new messages?|unread messages?)",
        RegexOption.IGNORE_CASE,
    )
private val SENT_SUMMARY_COUNT_REGEX =
    Regex("(?:发来|發來|共有|共|还有|還有)\\s*(\\d{1,4})(\\+?)\\s*(?:条|條)(?:新?消息|新?訊息|未读|未讀)")
private val TITLE_COUNT_REGEX =
    Regex(
        "\\s*[\\[【(（](\\d{1,4})(\\+?)\\s*(?:条(?:新消息|未读消息|消息|未读)?|條(?:新訊息|未讀訊息|訊息|未讀)?|new messages?|unread messages?|msgs?|messages?)[\\]】)）]\\s*$",
        RegexOption.IGNORE_CASE,
    )
private val META_COUNT_REGEX =
    Regex(
        "(\\d{1,4})(\\+?)\\s*(?:条新消息|条未读消息|条消息|条未读|條新訊息|條未讀訊息|條訊息|條未讀|new messages?|unread messages?|messages?|msgs?)",
        RegexOption.IGNORE_CASE,
    )

internal const val HIDDEN_NOTIFICATION_FLAGS =
    Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY

internal fun isHiddenLiveNotification(flags: Int): Boolean = flags and HIDDEN_NOTIFICATION_FLAGS != 0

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
    private val trackedKeys = ConcurrentHashMap.newKeySet<String>()
    private val feeds = ConcurrentHashMap<LiveTileKey, MutableState<LiveTileFeed?>>()

    fun feed(
        packageName: String,
        profile: Long?,
    ): LiveTileFeed? = feeds.getOrPut(LiveTileKey(packageName, profile)) { mutableStateOf(null) }.value

    fun clearRecent(
        packageName: String,
        profile: Long?,
    ) = update {
        table.clearRecent(LiveTileKey(packageName, profile))
    }

    fun connected(listener: NotificationListenerService) =
        update {
            val active = runCatching { listener.activeNotifications }.getOrNull().orEmpty()
            val parsed = active.mapNotNull { parse(listener, it, table.active(it.key)) }
            trackedKeys.clear()
            for (item in parsed) trackedKeys.add(item.key)
            table.replaceActive(parsed)
        }

    fun posted(
        listener: Context,
        sbn: StatusBarNotification,
    ) {
        val hidden = isHiddenLiveNotification(sbn.notification.flags)
        if (hidden && sbn.key !in trackedKeys) return
        if (!hidden) trackedKeys.add(sbn.key)
        update {
            val parsed = parse(listener, sbn, table.active(sbn.key))
            if (parsed != null) {
                trackedKeys.add(sbn.key)
                table.post(parsed)
            } else {
                trackedKeys.remove(sbn.key)
                table.remove(sbn.key)
            }
        }
    }

    fun removed(key: String) {
        if (!trackedKeys.remove(key)) return
        update { table.remove(key) }
    }

    fun disconnected() {
        trackedKeys.clear()
        update { table.clearActive() }
    }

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

    private fun update(change: () -> Boolean) {
        worker.launch {
            if (!change()) return@launch
            publish(table.snapshot())
        }
    }

    private fun publish(snapshot: Map<LiveTileKey, LiveTileFeed>) {
        for ((key, feed) in snapshot) {
            val state = feeds.getOrPut(key) { mutableStateOf(null) }
            if (state.value != feed) state.value = feed
        }
        for ((key, state) in feeds) {
            if (key !in snapshot && state.value != null) state.value = null
        }
    }

    private fun parse(
        context: Context,
        sbn: StatusBarNotification,
        existing: LiveNotification? = null,
    ): LiveNotification? {
        val n = sbn.notification
        if (isHiddenLiveNotification(n.flags)) return null
        val extras = n.extras ?: Bundle.EMPTY
        val rawTitle = runCatching { extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() }.getOrNull().orEmpty().trim()
        val rawBigTitle = runCatching { extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString() }.getOrNull().orEmpty().trim()
        val rawSubText = runCatching { extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() }.getOrNull().orEmpty().trim()
        val rawSummaryText = runCatching { extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString() }.getOrNull().orEmpty().trim()
        val rawBigText = runCatching { extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() }.getOrNull().orEmpty().trim()
        val rawText =
            runCatching { extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() }.getOrNull().orEmpty().trim()
                .ifEmpty { rawBigText }
        if (rawTitle.isEmpty() && rawText.isEmpty()) return null

        val messages = messagingMessages(extras)
        val inboxCount =
            runCatching { extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) }
                .getOrNull()
                ?.count { !it.isNullOrBlank() }
                ?: 0
        val structuredCount = max(messagingMessageCount(extras, messages), inboxCount)
        val count =
            extractLiveNotificationCount(
                number = n.number,
                title = rawTitle,
                text = rawText,
                extraMeta = listOf(rawBigTitle, rawSubText, rawSummaryText),
                extraBody = if (rawBigText == rawText) "" else rawBigText,
                structuredCount = structuredCount,
            )
        val cleanedTitle = cleanLiveNotificationTitle(rawTitle)
        val cleanedText = cleanLiveNotificationText(rawText)
        val profile = profileOf(context, sbn.user)
        val unchanged =
            existing != null &&
                existing.packageName == sbn.packageName &&
                existing.profile == profile &&
                existing.title == cleanedTitle &&
                existing.text == cleanedText &&
                existing.time == sbn.postTime &&
                existing.count == count
        if (unchanged) return existing
        val avatar = extractAvatar(context, n, extras, messages)
        return LiveNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            profile = profile,
            title = cleanedTitle,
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
        messages: List<Notification.MessagingStyle.Message>,
    ): ImageBitmap? {
        messagingPersonIcon(messages)?.let { iconToBitmap(context, it)?.let { bmp -> return bmp } }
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

    private fun messagingMessages(extras: Bundle): List<Notification.MessagingStyle.Message> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val raw =
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                }
            }.getOrNull() ?: return emptyList()
        return runCatching { Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw) }.getOrNull().orEmpty()
    }

    private fun messagingMessageCount(
        extras: Bundle,
        messages: List<Notification.MessagingStyle.Message>,
    ): Int {
        if (messages.size <= 1) return messages.size
        val self =
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    extras.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON)
                }
            }.getOrNull()
        val incoming =
            messages.count { msg ->
                val sender = runCatching { msg.senderPerson }.getOrNull()
                sender != null && (self == null || !samePerson(sender, self))
            }
        return if (incoming > 0) incoming else messages.size
    }

    private fun samePerson(
        a: Person,
        b: Person,
    ): Boolean {
        val ak = a.key
        val bk = b.key
        if (!ak.isNullOrEmpty() && !bk.isNullOrEmpty()) return ak == bk
        if (a.uri != null && a.uri == b.uri) return true
        return a.name != null && a.name.toString() == b.name?.toString()
    }

    private fun messagingPersonIcon(messages: List<Notification.MessagingStyle.Message>): Icon? {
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
