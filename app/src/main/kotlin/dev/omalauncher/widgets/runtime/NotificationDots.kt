package dev.omalauncher.widgets.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.content.Context
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class DotKey(
    val packageName: String,
    val profile: Long?,
    val shortcut: String? = null,
)

/** Launcher3's rules. Android's own dot settings are [Ranking.canShowBadge]'s. */
internal fun countsForDot(
    flags: Int,
    channel: String?,
    title: CharSequence?,
    text: CharSequence?,
): Boolean {
    if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
    // An app that predates channels can't turn dots off for its ongoing notifications, so they don't get one.
    if (channel == NotificationChannel.DEFAULT_CHANNEL_ID && flags and Notification.FLAG_ONGOING_EVENT != 0) return false
    return !title.isNullOrEmpty() || !text.isNullOrEmpty()
}

internal class DotTable {
    private class Entry(
        val owner: DotKey,
        var shows: Boolean,
    )

    private val entries = HashMap<String, Entry>()

    fun post(
        key: String,
        owner: DotKey,
        shows: Boolean,
    ): Boolean {
        val prev = entries.put(key, Entry(owner, shows))
        return (prev?.shows == true) != shows || (shows && prev?.owner != owner)
    }

    fun remove(key: String): Boolean = entries.remove(key)?.shows == true

    fun clear(): Boolean {
        val hadShown = entries.values.any { it.shows }
        entries.clear()
        return hadShown
    }

    fun rank(shows: (String) -> Boolean): Boolean {
        var changed = false
        for ((key, entry) in entries) {
            val next = shows(key)
            if (entry.shows != next) {
                entry.shows = next
                changed = true
            }
        }
        return changed
    }

    fun dots(): Set<DotKey> =
        buildSet {
            for (entry in entries.values) {
                if (!entry.shows) continue
                add(entry.owner.copy(shortcut = null))
                add(entry.owner)
            }
        }
}

object NotificationDots {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1) + CoroutineExceptionHandler { _, e -> Log.w("widgets", "notification dots", e) })

    private val table = DotTable()
    private val trackedKeys = ConcurrentHashMap.newKeySet<String>()
    private val scratchRanking = Ranking()

    private var current by mutableStateOf(emptySet<DotKey>())

    fun has(
        packageName: String,
        profile: Long?,
        shortcut: String? = null,
    ): Boolean {
        val dots = current
        return dots.isNotEmpty() && DotKey(packageName, profile, shortcut) in dots
    }

    fun connected(listener: NotificationListenerService) =
        update {
            val active = runCatching { listener.activeNotifications }.getOrNull().orEmpty()
            val ranking = runCatching { listener.currentRanking }.getOrNull()
            var changed = table.clear()
            trackedKeys.clear()
            if (ranking != null) {
                for (sbn in active) {
                    if (put(listener, sbn, ranking)) changed = true
                }
            }
            changed
        }

    fun posted(
        listener: Context,
        sbn: StatusBarNotification,
        ranking: RankingMap,
    ) {
        val summary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (summary && sbn.key !in trackedKeys) return
        if (!summary) trackedKeys.add(sbn.key)
        update { put(listener, sbn, ranking) }
    }

    fun removed(key: String) {
        if (!trackedKeys.remove(key)) return
        update { table.remove(key) }
    }

    fun ranked(ranking: RankingMap) {
        if (trackedKeys.isEmpty()) return
        update {
            table.rank { ranking.getRanking(it, scratchRanking) && scratchRanking.canShowBadge() }
        }
    }

    fun disconnected() {
        trackedKeys.clear()
        update { table.clear() }
    }

    private fun update(change: () -> Boolean) {
        worker.launch {
            if (!change()) return@launch
            val next = table.dots()
            if (next != current) current = next
        }
    }

    private fun put(
        context: Context,
        sbn: StatusBarNotification,
        ranking: RankingMap,
    ): Boolean {
        val ranked = ranking.getRanking(sbn.key, scratchRanking)
        val n = sbn.notification
        // Another app's extras can fail to unparcel; such a notification just gets no dot.
        val counts = runCatching { countsForDot(n.flags, scratchRanking.channel?.id, n.extras.getCharSequence(Notification.EXTRA_TITLE), n.extras.getCharSequence(Notification.EXTRA_TEXT)) }.getOrDefault(false)
        return if (counts) {
            trackedKeys.add(sbn.key)
            table.post(sbn.key, DotKey(sbn.packageName, profileOf(context, sbn.user), n.shortcutId), ranked && scratchRanking.canShowBadge())
        } else {
            trackedKeys.remove(sbn.key)
            table.remove(sbn.key)
        }
    }

    private fun profileOf(
        context: Context,
        user: UserHandle,
    ): Long? = if (user == Process.myUserHandle()) null else context.getSystemService(UserManager::class.java).getSerialNumberForUser(user)
}
