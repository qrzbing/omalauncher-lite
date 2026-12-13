package dev.omalauncher.widgets

import dev.omalauncher.apps.appPhonetics
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Budget
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Host
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WpAppListFaceTest {
    private val faceFile = File("src/main/assets/widgets/70-wp-applist.owl")

    @Test fun bundledRightPageIsWpAppListAndDefaultTilesSitOnPageOne() {
        val face = Compiler.compile(faceFile.readText())
        assertEquals(OwlKind.Face, face.kind)
        assertEquals(2, face.page)
        assertEquals(emptyList<String>(), face.warnings)

        val weather = Compiler.compile(File("src/main/assets/widgets/15-china-weather.owl").readText())
        val owl = Compiler.compile(File("src/main/assets/widgets/60-owl.owl").readText())
        assertEquals(1, weather.page)
        assertEquals(1, owl.page)
    }

    @Test fun groupsChineseAppsByPinyinAndMatchesPinyinAndInitials() {
        val program = Compiler.compile(faceFile.readText())
        val fakeHan = mapOf(
            "微信" to "wei xin",
            "支付宝" to "zhi fu bao",
            "哔哩哔哩" to "bi li bi li",
        )
        fun drawerApp(key: String, name: String, score: Double = 0.0): Obj {
            val (pinyin, initials) = appPhonetics(name) { fakeHan.getValue(it) }
            return Obj(
                mapOf(
                    "key" to Str(key),
                    "kind" to Str("android"),
                    "name" to Str(name),
                    "pinyin" to Str(pinyin),
                    "pinyinInitials" to Str(initials),
                    "label" to Str(name),
                    "icon" to Str("icon:$key"),
                    "hasIcon" to Bool(true),
                    "initials" to Str(name.take(1)),
                    "dot" to Bool(false),
                    "paused" to Bool(false),
                    "actions" to Lst(listOf(Str("pin"), Str("info"))),
                    "score" to Num(score),
                    "alias" to Null,
                    "profile" to Null,
                ),
            )
        }

        val drawerSource = Obj(
            mapOf(
                "apps" to Lst(
                    listOf(
                        drawerApp("a:wechat", "微信", score = 12.0),
                        drawerApp("a:alipay", "支付宝", score = 8.0),
                        drawerApp("a:bili", "哔哩哔哩"),
                        drawerApp("a:chrome", "Chrome"),
                        drawerApp("a:12306", "12306"),
                    ),
                ),
                "monochrome" to Bool(false),
                "work" to Null,
            ),
        )

        fun evalGlobals(query: String): Map<String, Value> {
            val slots = arrayOfNulls<Value>(program.globals.size)
            val host =
                object : Host {
                    override val budget = Budget()
                    override fun read(slot: Int): Value = slots[slot] ?: Null
                    override fun write(slot: Int, value: Value) {
                        slots[slot] = value
                    }
                    override fun theme(name: String): Int? = 0xFFFFFFFF.toInt()
                    override fun time(): Double = 0.0
                    override fun act(name: String, args: List<Value>) {}
                }
            val env = Env.root(host)
            val values = HashMap<String, Value>()
            program.globals.forEachIndexed { slot, g ->
                val v =
                    when (g) {
                        is Global.Source -> if (g.kind == "android.drawer") drawerSource else Null
                        is Global.State -> if (g.name == "query") Str(query) else host.budget.eval(g.init, env)
                        is Global.Let -> host.budget.eval(g.value, env)
                        is Global.Asset -> g.value
                        is Global.Sampled -> Null
                    }
                slots[slot] = v
                values[g.name] = v
            }
            return values
        }

        val all = evalGlobals("")
        val buckets = (all["activeBuckets"] as Lst).items.map { (it as Str).v }
        assertEquals(listOf("#", "B", "C", "W", "Z"), buckets)

        val rowKeys = (all["rowKeys"] as Lst).items.map { (it as Str).v }
        assertEquals(0, rowKeys.indexOf("h:most"))
        assertTrue(rowKeys.indexOf("h:W") > rowKeys.indexOf("h:C"))
        assertEquals("a:a:wechat", rowKeys[rowKeys.indexOf("h:W") + 1])

        val byInitials = (evalGlobals("zfb")["matched"] as Lst).items.map { ((it as Obj).fields["name"] as Str).v }
        assertEquals(listOf("支付宝"), byInitials)

        val byPinyin = (evalGlobals("weixin")["matched"] as Lst).items.map { ((it as Obj).fields["name"] as Str).v }
        assertEquals(listOf("微信"), byPinyin)

        val byHan = (evalGlobals("哔哩")["matched"] as Lst).items.map { ((it as Obj).fields["name"] as Str).v }
        assertEquals(listOf("哔哩哔哩"), byHan)
    }
}
