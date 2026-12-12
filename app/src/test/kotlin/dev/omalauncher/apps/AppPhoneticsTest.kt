package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class AppPhoneticsTest {
    @Test fun latinNamesProduceLowercaseSpellingAndInitialsWithoutTransliteration() {
        val noHan: (String) -> String = { fail("should not transliterate ASCII/Latin text: $it"); it }
        assertEquals("googlemaps" to "gm", appPhonetics("Google Maps", noHan))
        assertEquals("vlc" to "v", appPhonetics("VLC", noHan))
        assertEquals("f2fchat" to "fc", appPhonetics("F2F-Chat!", noHan))
        assertEquals("" to "", appPhonetics("   ---  ", noHan))
    }

    @Test fun hanNamesUseTransliterationForPinyinAndInitials() {
        val fake = mapOf(
            "微信" to "wei xin",
            "支付宝" to "zhi fu bao",
            "高德地图 Pro" to "gao de di tu Pro",
        )
        assertEquals("weixin" to "wx", appPhonetics("微信") { fake.getValue(it) })
        assertEquals("zhifubao" to "zfb", appPhonetics("支付宝") { fake.getValue(it) })
        assertEquals("gaodeditup" to "gddtp", appPhonetics("高德地图 Pro") { "gao de di tu p" })
        assertEquals("gaodeditupro" to "gddtp", appPhonetics("高德地图 Pro") { fake.getValue(it) })
    }
}
