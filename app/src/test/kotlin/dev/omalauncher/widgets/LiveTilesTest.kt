package dev.omalauncher.widgets

import android.app.Notification
import dev.omalauncher.ui.home.formatLiveAgo
import dev.omalauncher.ui.home.formatLiveTileCount
import dev.omalauncher.widgets.runtime.LiveNotification
import dev.omalauncher.widgets.runtime.LiveTileKey
import dev.omalauncher.widgets.runtime.LiveTileTable
import dev.omalauncher.widgets.runtime.cleanLiveNotificationText
import dev.omalauncher.widgets.runtime.cleanLiveNotificationTitle
import dev.omalauncher.widgets.runtime.extractLiveNotificationCount
import dev.omalauncher.widgets.runtime.isHiddenLiveNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LiveTilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test fun extractsNotificationCountsAndCleansLeadingPrefix() {
        assertEquals(1, extractLiveNotificationCount(0, "Paseo", "Agent finished"))
        assertEquals(4, extractLiveNotificationCount(4, "Mail", "Inbox"))
        assertEquals(3, extractLiveNotificationCount(1, "张三", "[3条] 张三: 晚上吃什么"))
        assertEquals("张三: 晚上吃什么", cleanLiveNotificationText("[3条] 张三: 晚上吃什么"))
        assertEquals(32, extractLiveNotificationCount(1, "大蒙的水果团购[表情]群", "[32条]大蒙团购: [表情]到货通知"))
        assertEquals("大蒙团购: [表情]到货通知", cleanLiveNotificationText("[32条]大蒙团购: [表情]到货通知"))
        assertEquals(5, extractLiveNotificationCount(1, "微信", "2个联系人发来5条新消息"))
        assertEquals(5, extractLiveNotificationCount(1, "QQ", "2个联系人发来5条消息"))
        assertEquals(2, extractLiveNotificationCount(1, "NUAA Black Yuan Club(2条新消息)", "beckzpchen: 不知道怎么训的"))
        assertEquals(12, extractLiveNotificationCount(1, "工作群（12条新消息）", "最新回复"))
        assertEquals(100, extractLiveNotificationCount(1, "工作群(99+条新消息)", "最新回复"))
        assertEquals("99+", formatLiveTileCount(extractLiveNotificationCount(1, "工作群(99+条新消息)", "最新回复")))
        assertEquals(7, extractLiveNotificationCount(1, "工作群（7条）", "最新回复"))
        assertEquals(6, extractLiveNotificationCount(1, "Telegram", "6 new messages"))
        assertEquals(4, extractLiveNotificationCount(0, "QQ", "新消息", extraMeta = listOf("4条新消息")))
        assertEquals(8, extractLiveNotificationCount(0, "Mail", "Inbox", extraMeta = listOf("8 messages")))
        assertEquals(5, extractLiveNotificationCount(0, "QQ", "摘要", extraBody = "2个群聊发来5条消息"))
        assertEquals(3, extractLiveNotificationCount(0, "Telegram", "Hi", structuredCount = 3))

        // Avoid false positives on ordinary chat text or numeric group names.
        assertEquals(1, extractLiveNotificationCount(0, "3条鱼群", "张三: 我买了3条鱼"))
        assertEquals(1, extractLiveNotificationCount(0, "Class(2026)", "张三: 我发了5条消息给你"))

        // Clean redundant trailing counters from titles while keeping counter-only titles non-empty.
        assertEquals("NUAA Black Yuan Club", cleanLiveNotificationTitle("NUAA Black Yuan Club(2条新消息)"))
        assertEquals("工作群", cleanLiveNotificationTitle("工作群（7条）"))
        assertEquals("(2条新消息)", cleanLiveNotificationTitle("(2条新消息)"))
    }

    @Test fun tableAggregatesPerProfileAndRetainsRecentAfterDismiss() {
        val table = LiveTileTable(maxRecentPerApp = 2)
        val mainKey = LiveTileKey("com.tencent.mm", null)
        val cloneKey = LiveTileKey("com.tencent.mm", 999L)

        table.post(LiveNotification("k1", "com.tencent.mm", null, "张三", "你好", 1_000L, count = 2))
        table.post(LiveNotification("k2", "com.tencent.mm", null, "李四", "开会吗", 2_000L, count = 3))
        table.post(LiveNotification("k3", "com.tencent.mm", 999L, "工作号", "审批", 3_000L, count = 1))

        val snap1 = table.snapshot()
        assertEquals(5, snap1[mainKey]!!.activeCount)
        assertEquals(listOf("k2", "k1"), snap1[mainKey]!!.active.map { it.key })
        assertEquals(1, snap1[cloneKey]!!.activeCount)

        // Clearing active notifications drops activeCount to 0 while keeping recent history.
        table.remove("k1")
        table.remove("k2")
        val snap2 = table.snapshot()
        assertEquals(0, snap2[mainKey]!!.activeCount)
        assertTrue(snap2[mainKey]!!.active.isEmpty())
        assertEquals(listOf("李四", "张三"), snap2[mainKey]!!.recent.map { it.title })
        assertFalse(snap2[mainKey]!!.recent.first().live)

        // Recent list is bounded by maxRecentPerApp.
        table.post(LiveNotification("k4", "com.tencent.mm", null, "王五", "收到", 4_000L, count = 1))
        val snap3 = table.snapshot()
        assertEquals(listOf("王五", "李四"), snap3[mainKey]!!.recent.map { it.title })

        table.remove("k4")
        table.clearRecent(mainKey)
        assertNull(table.snapshot()[mainKey])
    }

    @Test fun liveTileSettingsPersistsVersionedPrefsAndCleansUpDefaults() {
        val file = File(tmp.root, "live-tiles.json")
        val store = LiveTileSettings(file)
        assertEquals(LiveTilePrefs(enabled = true, privacy = false, keepRecent = false), store["a:com.tencent.mm"])

        store.update("a:com.tencent.mm") { it.copy(privacy = true, keepRecent = true) }
        store.update("a:sh.paseo") { it.copy(enabled = false) }

        val reloaded = LiveTileSettings(file)
        assertEquals(LiveTilePrefs(enabled = true, privacy = true, keepRecent = true), reloaded["a:com.tencent.mm"])
        assertEquals(LiveTilePrefs(enabled = false, privacy = false, keepRecent = false), reloaded["a:sh.paseo"])

        reloaded.remove("a:com.tencent.mm")
        val afterRemove = LiveTileSettings(file)
        assertEquals(LiveTilePrefs(), afterRemove["a:com.tencent.mm"])
    }

    @Test fun formatsCountsAndRelativeTime() {
        assertEquals("1", formatLiveTileCount(1))
        assertEquals("99", formatLiveTileCount(99))
        assertEquals("99+", formatLiveTileCount(100))

        val now = 1_000_000_000L
        assertEquals("now", formatLiveAgo(now - 20_000L, now))
        assertEquals("5m", formatLiveAgo(now - 5 * 60_000L, now))
        assertEquals("2h", formatLiveAgo(now - 2 * 3_600_000L, now))
        assertEquals("3d", formatLiveAgo(now - 3 * 86_400_000L, now))
    }

    @Test fun tableSkipsNoOpUpdatesAndFiltersOngoingFlags() {
        assertTrue(isHiddenLiveNotification(Notification.FLAG_ONGOING_EVENT))
        assertTrue(isHiddenLiveNotification(Notification.FLAG_FOREGROUND_SERVICE))
        assertTrue(isHiddenLiveNotification(Notification.FLAG_GROUP_SUMMARY))
        assertFalse(isHiddenLiveNotification(Notification.FLAG_AUTO_CANCEL))

        val table = LiveTileTable()
        val item = LiveNotification("k1", "com.tencent.mm", null, "张三", "你好", 1_000L, count = 1)
        assertTrue(table.post(item))
        assertFalse(table.post(item))
        assertFalse(table.remove("missing"))
        assertTrue(table.remove("k1"))
        assertFalse(table.remove("k1"))
        assertFalse(table.clearActive())
    }
}
