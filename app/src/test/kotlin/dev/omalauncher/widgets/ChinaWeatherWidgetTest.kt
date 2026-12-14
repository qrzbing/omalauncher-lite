package dev.omalauncher.widgets

import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.runtime.HttpResult
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetInstance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.Collections

class ChinaWeatherWidgetTest {
    private val widgetFile = File("src/main/assets/widgets/15-china-weather.owl")

    private val cityFixture =
        """[{"affiliation":"江苏, 中国","key":"weathercn:101190101","latitude":"32.048","locationKey":"weathercn:101190101","longitude":"118.769","name":"南京市","status":0,"timeZoneShift":28800}]"""

    private val weatherFixture =
        """
        {
          "current": {
            "temperature": {"value": "7"},
            "feelsLike": {"value": "1"},
            "humidity": {"value": "96"},
            "pressure": {"value": "1022"},
            "uvIndex": "0",
            "visibility": {"value": ""},
            "weather": "18",
            "pubTime": "2026-12-12T23:25:08+08:00",
            "wind": {"direction": {"value": "72.0"}, "speed": {"value": "14.0"}}
          },
          "aqi": {"aqi": "20", "pm25": "4", "pm10": "9", "o3": "62", "no2": "12", "so2": "5", "co": "0.47"},
          "alerts": [
            {"title": "南京海区大风黄色预警", "detail": "预计未来24小时风力较大", "pubTime": "2026-12-12T10:40:00+08:00"}
          ],
          "minutely": {
            "precipitation": {
              "description": "一小时后会下小雨",
              "value": [0, 0, 0.05, 0.1]
            }
          },
          "forecastHourly": {
            "temperature": {"value": [8, 7, 6, 5, 4, 3, 2, 3]},
            "weather": {"value": [7, 301, 7, 7, 7, 2, 1, 0]},
            "wind": {"value": [
              {"datetime": "2026-12-13T00:00:00.000+08:00"},
              {"datetime": "2026-12-13T01:00:00.000+08:00"},
              {"datetime": "2026-12-13T02:00:00.000+08:00"},
              {"datetime": "2026-12-13T03:00:00.000+08:00"},
              {"datetime": "2026-12-13T04:00:00.000+08:00"},
              {"datetime": "2026-12-13T05:00:00.000+08:00"},
              {"datetime": "2026-12-13T06:00:00.000+08:00"},
              {"datetime": "2026-12-13T07:00:00.000+08:00"}
            ]}
          },
          "forecastDaily": {
            "temperature": {"value": [
              {"from": "9", "to": "2"},
              {"from": "8", "to": "1"},
              {"from": "6", "to": "0"},
              {"from": "5", "to": "-1"},
              {"from": "4", "to": "-2"},
              {"from": "6", "to": "0"},
              {"from": "7", "to": "1"},
              {"from": "8", "to": "2"}
            ]},
            "weather": {"value": [
              {"from": "6", "to": "7"},
              {"from": "8", "to": "7"},
              {"from": "2", "to": "6"},
              {"from": "1", "to": "1"},
              {"from": "0", "to": "0"},
              {"from": "1", "to": "2"},
              {"from": "0", "to": "0"},
              {"from": "0", "to": "0"}
            ]},
            "precipitationProbability": {"value": ["60", "30", "10", "0", "0", "20", "0", "0"]},
            "sunRiseSet": {"value": [
              {"from": "2026-12-12T06:56:00+08:00", "to": "2026-12-12T17:01:00+08:00"},
              {"from": "2026-12-13T06:56:00+08:00", "to": "2026-12-13T17:01:00+08:00"},
              {"from": "2026-12-14T06:57:00+08:00", "to": "2026-12-14T17:02:00+08:00"},
              {"from": "2026-12-15T06:58:00+08:00", "to": "2026-12-15T17:02:00+08:00"},
              {"from": "2026-12-16T06:58:00+08:00", "to": "2026-12-16T17:02:00+08:00"},
              {"from": "2026-12-17T06:59:00+08:00", "to": "2026-12-17T17:03:00+08:00"},
              {"from": "2026-12-18T06:59:00+08:00", "to": "2026-12-18T17:03:00+08:00"},
              {"from": "2026-12-19T07:00:00+08:00", "to": "2026-12-19T17:03:00+08:00"}
            ]}
          }
        }
        """.trimIndent()

    private fun appEntry(
        pkg: String,
        name: String,
    ) = Obj(
        mapOf(
            "key" to Str("$pkg/.MainActivity"),
            "name" to Str(name),
            "package" to Str(pkg),
            "profile" to Null,
        ),
    )

    private fun runWidget(
        location: Value,
        apps: List<Value>,
        setup: (WidgetInstance, (String) -> Int) -> Unit = { _, _ -> },
        body: suspend (WidgetInstance, (String) -> Int, List<String>, List<String>, List<Boolean>, List<String>) -> Unit,
    ) = runBlocking {
        val program = Compiler.compile(widgetFile.readText())
        assertEquals(emptyList<String>(), program.warnings)
        val urls = Collections.synchronizedList(ArrayList<String>())
        val actions = Collections.synchronizedList(ArrayList<String>())
        val screens = Collections.synchronizedList(ArrayList<Boolean>())
        val errors = Collections.synchronizedList(ArrayList<String>())

        val base =
            Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services

        val services =
            object : Services by base {
                override suspend fun http(
                    url: String,
                    headers: Map<String, String>,
                    timeoutSeconds: Int,
                    body: ByteArray?,
                    method: String,
                    pin: String?,
                ): HttpResult {
                    urls += url
                    return when {
                        "/wtr-v3/location/city/" in url -> HttpResult(cityFixture, "", 200)
                        "/wtr-v3/weather/all" in url -> HttpResult(weatherFixture, "", 200)
                        else -> HttpResult("{}", "", 404)
                    }
                }

                override fun android(name: String): Value =
                    when (name) {
                        "location" -> location
                        "apps" -> Lst(apps)
                        else -> Null
                    }

                override fun act(
                    name: String,
                    args: List<Value>,
                    done: () -> Unit,
                ) {
                    actions += "$name:${args.joinToString(",")}"
                    done()
                }
            }

        val w = WidgetInstance(program, services, { errors += it }, onScreen = { screens += it })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val slot = { name: String -> program.globals.indexOfFirst { it.name == name } }
        setup(w, slot)
        Snapshot.sendApplyNotifications()
        scope.launch {
            while (isActive) {
                Snapshot.sendApplyNotifications()
                delay(5)
            }
        }
        w.start(scope) { true }
        try {
            body(w, slot, urls, actions, screens, errors)
        } finally {
            w.stop()
            scope.cancel()
        }
    }

    @Test fun resolvesGeoAndFetchesXiaomiWeatherAndOpensBreezyWeatherOnTap() {
        val fix =
            Obj(
                mapOf(
                    "granted" to Bool(true),
                    "available" to Bool(true),
                    "lat" to Num(32.048),
                    "lon" to Num(118.769),
                ),
            )
        runWidget(fix, listOf(appEntry("org.breezyweather", "Breezy Weather"))) { w, slot, urls, actions, screens, errors ->
            val deadline = System.currentTimeMillis() + 3000
            while (w.read(slot("ready")) != Bool(true) && System.currentTimeMillis() < deadline) delay(20)

            assertEquals(emptyList<String>(), errors.toList())
            assertEquals(Bool(true), w.read(slot("ready")))
            assertEquals(Num(7.0), w.read(slot("tempNow")))
            assertEquals(Num(1.0), w.read(slot("feels")))
            assertEquals(Num(20.0), w.read(slot("aqiVal")))
            assertEquals(Bool(true), w.read(slot("rainSoon")))
            assertEquals(Str("南京市"), w.read(slot("placeName")))
            assertEquals(7, (w.read(slot("days")) as Lst).items.size)
            assertEquals(3, (w.read(slot("steps")) as Lst).items.size)
            assertEquals(1, (w.read(slot("alerts")) as Lst).items.size)
            assertTrue(urls.any { "/wtr-v3/location/city/geo?latitude=32.048&longitude=118.769" in it })
            assertTrue(urls.any { "/wtr-v3/weather/all?" in it && "locationKey=weathercn%3A101190101" in it })

            w.program.onTap!!.run(w.root, emptyList())
            assertEquals(listOf("androidApp:org.breezyweather/.MainActivity"), actions.toList())
            assertEquals(emptyList<Boolean>(), screens.toList())
        }
    }

    @Test fun searchesTypedCityAndFallsBackToScreenWhenTargetAppIsNotInstalled() {
        val noFix = Obj(mapOf("granted" to Bool(false), "available" to Bool(false)))
        runWidget(
            noFix,
            emptyList(),
            setup = { w, slot -> w.write(slot("city"), Str("南京")) },
        ) { w, slot, urls, actions, screens, errors ->
            val deadline = System.currentTimeMillis() + 3000
            while (w.read(slot("ready")) != Bool(true) && System.currentTimeMillis() < deadline) delay(20)

            assertEquals(emptyList<String>(), errors.toList())
            assertEquals(Bool(true), w.read(slot("ready")))
            assertTrue(urls.any { "/wtr-v3/location/city/search?name=%E5%8D%97%E4%BA%AC" in it })

            w.program.onTap!!.run(w.root, emptyList())
            assertEquals(emptyList<String>(), actions.toList())
            assertEquals(listOf(true), screens.toList())
        }
    }

    @Test fun directLocationKeyUsesCityInfoAndCustomAppPkgLaunchesThatApp() {
        val noFix = Obj(mapOf("granted" to Bool(false), "available" to Bool(false)))
        runWidget(
            noFix,
            listOf(
                appEntry("org.breezyweather", "Breezy Weather"),
                appEntry("com.example.weather", "My Weather"),
            ),
            setup = { w, slot ->
                w.write(slot("city"), Str("weathercn:101190101"))
                w.write(slot("appPkg"), Str("com.example.weather"))
            },
        ) { w, slot, urls, actions, screens, errors ->
            val deadline = System.currentTimeMillis() + 3000
            while (w.read(slot("ready")) != Bool(true) && System.currentTimeMillis() < deadline) delay(20)

            assertEquals(emptyList<String>(), errors.toList())
            assertEquals(Bool(true), w.read(slot("ready")))
            assertTrue(urls.any { "/wtr-v3/location/city/info?locationKey=weathercn%3A101190101" in it })

            w.program.onTap!!.run(w.root, emptyList())
            assertEquals(listOf("androidApp:com.example.weather/.MainActivity"), actions.toList())
            assertEquals(emptyList<Boolean>(), screens.toList())

            // Clearing appPkg switches tap back to the built-in details screen.
            w.write(slot("appPkg"), Str(""))
            w.program.onTap!!.run(w.root, emptyList())
            assertEquals(listOf(true), screens.toList())
        }
    }
}
