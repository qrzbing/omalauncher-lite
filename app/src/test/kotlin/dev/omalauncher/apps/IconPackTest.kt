package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import java.lang.reflect.Proxy
import javax.xml.parsers.DocumentBuilderFactory

class IconPackTest {
    @Test fun readsAppfilterComponents() {
        assertEquals("com.android.chrome" to "com.google.android.apps.chrome.Main", IconPack.appfilterComponent("ComponentInfo{com.android.chrome/com.google.android.apps.chrome.Main}"))
        // Short class names count from the package, as in the manifest.
        assertEquals("org.mozilla.firefox" to "org.mozilla.firefox.App", IconPack.appfilterComponent("ComponentInfo{org.mozilla.firefox/.App}"))
    }

    @Test fun skipsWhatIsNoComponent() {
        // Packs list placeholders like these for apps they haven't drawn yet.
        assertNull(IconPack.appfilterComponent("ComponentInfo{:LAUNCHER_ACTION_APP_DRAWER}"))
        assertNull(IconPack.appfilterComponent(""))
        assertNull(IconPack.appfilterComponent("ComponentInfo{com.example/}"))
    }

    @Test fun readsDrawableXmlItems() {
        val xml =
            """
            <resources>
                <category title="Social" />
                <item drawable="wechat" />
                <item drawable="wechat_alt" />
                <item drawable="  " />
            </resources>
            """.trimIndent()
        val names = LinkedHashSet<String>()
        IconPack.readDrawableList(domPullParser(xml), names)
        assertEquals(listOf("wechat", "wechat_alt"), names.toList())
    }

    @Test fun filtersDrawableNamesWithPrefixPriority() {
        val all = listOf("a_wechat_pro", "bilibili", "wechat", "wechat_alt", "we_work")
        assertEquals(listOf("wechat", "wechat_alt", "a_wechat_pro"), IconPack.filterDrawableNames(all, "wechat"))
        assertEquals(listOf("we_work"), IconPack.filterDrawableNames(all, "we work"))
        assertEquals(all, IconPack.filterDrawableNames(all, "   "))
    }

    /** Minimal XmlPullParser backed by JDK DOM, since Android's local unit-test android.jar stubs XmlPullParserFactory. */
    private fun domPullParser(xml: String): XmlPullParser {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        val elements = mutableListOf<Element>()
        fun walk(el: Element) {
            elements += el
            val children = el.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child is Element) walk(child)
            }
        }
        walk(doc.documentElement)
        var index = -1
        return Proxy.newProxyInstance(XmlPullParser::class.java.classLoader, arrayOf(XmlPullParser::class.java)) { _, method, args ->
            when (method.name) {
                "next" -> {
                    index++
                    if (index < elements.size) XmlPullParser.START_TAG else XmlPullParser.END_DOCUMENT
                }
                "getEventType" -> if (index in elements.indices) XmlPullParser.START_TAG else XmlPullParser.END_DOCUMENT
                "getName" -> elements.getOrNull(index)?.tagName
                "getAttributeValue" -> {
                    val attr = args?.getOrNull(1) as? String
                    val el = elements.getOrNull(index)
                    if (el != null && attr != null && el.hasAttribute(attr)) el.getAttribute(attr) else null
                }
                else -> null
            }
        } as XmlPullParser
    }
}
