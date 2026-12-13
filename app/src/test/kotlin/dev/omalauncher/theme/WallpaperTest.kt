package dev.omalauncher.theme

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class WallpaperTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fakeJpeg(size: Int = 2048): ByteArray =
        ByteArray(size).apply {
            this[0] = 0xFF.toByte()
            this[1] = 0xD8.toByte()
            this[2] = 0xFF.toByte()
            this[3] = 0xE0.toByte()
        }

    private fun fakePng(size: Int = 2048): ByteArray =
        ByteArray(size).apply {
            val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            sig.copyInto(this)
        }

    private fun pbFieldBytes(
        fieldNum: Int,
        payload: ByteArray,
    ): ByteArray =
        ByteArrayOutputStream().apply {
            write(WallpaperProtobuf.encodeVarint((fieldNum.toLong() shl 3) or 2L))
            write(WallpaperProtobuf.encodeVarint(payload.size.toLong()))
            write(payload)
        }.toByteArray()

    private fun pbFieldFixed64(
        fieldNum: Int,
        value: Long,
    ): ByteArray =
        ByteArrayOutputStream().apply {
            write(WallpaperProtobuf.encodeVarint((fieldNum.toLong() shl 3) or 1L))
            write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array())
        }.toByteArray()

    @Test fun protobufDecodesImageAndCollections() {
        val attr = WallpaperProtobuf.encodeString(1, "Photo by Jane")
        val imgMsg =
            ByteArrayOutputStream().apply {
                write(pbFieldFixed64(1, 9876543210L))
                write(WallpaperProtobuf.encodeString(2, "https://lh3.googleusercontent.com/abc"))
                write(WallpaperProtobuf.encodeString(3, "https://example.com/info"))
                write(pbFieldBytes(4, attr))
            }.toByteArray()

        val decoded = WallpaperProtobuf.decodeImage(imgMsg)
        assertEquals("9876543210", decoded.assetId)
        assertEquals("https://lh3.googleusercontent.com/abc", decoded.imageUrl)
        assertEquals("https://example.com/info", decoded.actionUrl)
        assertEquals("Photo by Jane", decoded.attribution)

        val colEntry =
            ByteArrayOutputStream().apply {
                write(WallpaperProtobuf.encodeString(1, "city_for_NTP"))
                write(WallpaperProtobuf.encodeString(2, "Cityscapes"))
            }.toByteArray()
        val cols = WallpaperProtobuf.decodeCollections(pbFieldBytes(1, colEntry))
        assertEquals(1, cols.size)
        assertEquals("city_for_NTP", cols[0].id)
        assertEquals("Cityscapes", cols[0].name)
    }

    @Test fun imageHeaderValidationChecksKnownFormats() {
        assertTrue(WallpaperIO.isValidImageBytes(fakeJpeg(32)))
        assertTrue(WallpaperIO.isValidImageBytes(fakePng(32)))
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        assertTrue(WallpaperIO.isValidImageBytes(webp))
        val avif = "\u0000\u0000\u0000\u001cftypavif\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        assertTrue(WallpaperIO.isValidImageBytes(avif))
        assertFalse(WallpaperIO.isValidImageBytes("<html>404 Not Found</html>".toByteArray()))
        assertFalse(WallpaperIO.isValidImageBytes(ByteArray(4)))
    }

    @Test fun googleImageOptionsRespectsExistingResizeSuffix() {
        val plain = "https://lh3.googleusercontent.com/proxy/photo123"
        assertEquals("$plain=w1440-h2560-p-k-no-nd-mv", WallpaperIO.addGoogleImageOptions(plain, 1440, 2560))

        val sized = "https://lh3.googleusercontent.com/proxy/photo123=w1920-h1080"
        assertEquals(sized, WallpaperIO.addGoogleImageOptions(sized, 1440, 2560))
    }

    @Test fun tomlConfigRoundTripsAndSupportsLegacySourcesPrefix() {
        val original =
            WallpaperConfig(
                enabled = true,
                intervalMinutes = 360,
                wifiOnly = true,
                strategy = WallpaperStrategy.RoundRobin,
                systemSync = SystemWallpaperSync.Lock,
                sources = listOf(WallpaperConfig.SOURCE_BING, WallpaperConfig.SOURCE_LOCAL, WallpaperConfig.SOURCE_CUSTOM),
                cacheMaxImages = 40,
                historySize = 15,
                bing = BingSourceConfig(weight = 3, markets = listOf("zh-CN", "ja-JP"), days = 5, catalogTtlHours = 12),
                chrome = ChromeSourceConfig(weight = 4, language = "en-US", collections = listOf("underwater", "city_for_NTP"), catalogTtlHours = 48),
                local = LocalSourceConfig(weight = 5, folders = listOf("content://tree/primary%3APictures%2FWall")),
                custom = CustomSourceConfig(weight = 2, urls = listOf("https://example.com/random.jpg")),
            )

        val encoded = WallpaperFile.encode(config = original)
        val text = Toml.write(encoded, WallpaperFile.HEADER)
        val parsed = Toml.parse(text)
        val decoded = WallpaperFile.decode(parsed)
        assertTrue(decoded.problems.isEmpty())
        assertEquals(original, decoded.config)

        val legacyToml =
            """
            enabled = true
            sources = ["bing", "chrome"]
            [sources.bing]
            weight = 5
            days = 4
            [sources.chrome]
            collections = ["all"]
            """.trimIndent()
        val legacyDecoded = WallpaperFile.decode(Toml.parse(legacyToml))
        assertTrue(legacyDecoded.problems.isEmpty())
        assertTrue(legacyDecoded.config.enabled)
        assertEquals(5, legacyDecoded.config.bing.weight)
        assertEquals(4, legacyDecoded.config.bing.days)
        assertEquals(listOf("all"), legacyDecoded.config.chrome.collections)
    }

    @Test fun schedulingHistoryAndCachePruningBehaveDeterministically() {
        val sources = listOf("bing", "chrome", "local")
        val (rr0, idx1) = orderWallpaperSources(sources, WallpaperStrategy.RoundRobin, { 1 }, 0)
        assertEquals(listOf("bing", "chrome", "local"), rr0)
        assertEquals(1, idx1)
        val (rr1, idx2) = orderWallpaperSources(sources, WallpaperStrategy.RoundRobin, { 1 }, idx1)
        assertEquals(listOf("chrome", "local", "bing"), rr1)
        assertEquals(2, idx2)

        val (weighted, _) = orderWallpaperSources(sources, WallpaperStrategy.WeightedRandom, { if (it == "chrome") 10 else 1 }, 0, Random(7))
        assertEquals(sources.toSet(), weighted.toSet())

        assertFalse(isWallpaperDue(enabled = false, intervalMinutes = 60, lastRotatedAt = 0L, nowMs = 10_000L))
        assertTrue(isWallpaperDue(enabled = true, intervalMinutes = 60, lastRotatedAt = 0L, nowMs = 10_000L))
        assertFalse(isWallpaperDue(enabled = true, intervalMinutes = 60, lastRotatedAt = 10_000L, nowMs = 10_000L + 59 * 60_000L))
        assertTrue(isWallpaperDue(enabled = true, intervalMinutes = 60, lastRotatedAt = 10_000L, nowMs = 10_000L + 60 * 60_000L))

        // Background job rotates only while screen is interactive and due.
        assertFalse(shouldRotateFromJob(enabled = true, intervalMinutes = 30, lastRotatedAt = 10_000L, nowMs = 10_000L + 35 * 60_000L, screenInteractive = false))
        assertTrue(shouldRotateFromJob(enabled = true, intervalMinutes = 30, lastRotatedAt = 10_000L, nowMs = 10_000L + 35 * 60_000L, screenInteractive = true))
        assertFalse(shouldRotateFromJob(enabled = true, intervalMinutes = 30, lastRotatedAt = 10_000L, nowMs = 10_000L + 10 * 60_000L, screenInteractive = true))

        // JobScheduler should not reschedule an identical periodic job (avoids immediate re-trigger on home return).
        assertTrue(wallpaperJobNeedsSchedule(existingPeriodMs = null, existingNetType = null, desiredPeriodMs = 30 * 60_000L, desiredNetType = 0))
        assertFalse(wallpaperJobNeedsSchedule(existingPeriodMs = 30 * 60_000L, existingNetType = 0, desiredPeriodMs = 30 * 60_000L, desiredNetType = 0))
        assertTrue(wallpaperJobNeedsSchedule(existingPeriodMs = 30 * 60_000L, existingNetType = 0, desiredPeriodMs = 60 * 60_000L, desiredNetType = 0))
        assertTrue(wallpaperJobNeedsSchedule(existingPeriodMs = 30 * 60_000L, existingNetType = 0, desiredPeriodMs = 30 * 60_000L, desiredNetType = 2))

        val hist = appendWallpaperHistory(listOf("a", "b", "c"), "b", maxSize = 3)
        assertEquals(listOf("a", "c", "b"), hist)
        assertEquals(listOf("c", "b", "d"), appendWallpaperHistory(hist, "d", maxSize = 3))

        val dir = tmp.newFolder("images")
        val files =
            (1..5).map { i ->
                File(dir, "img$i.jpg").apply {
                    writeBytes(fakeJpeg())
                    setLastModified(i * 10_000L)
                }
            }
        WallpaperIO.pruneImageCache(dir, maxImages = 2, keepPaths = setOf(files[0].canonicalPath))
        val left = dir.listFiles()?.map { it.name }?.toSet().orEmpty()
        assertEquals(2, left.size)
        assertTrue("img1.jpg" in left)
        assertTrue("img5.jpg" in left)

        val fallback = WallpaperIO.pickCachedFallback(dir, avoidPaths = setOf(files[4].absolutePath), Random(1))
        assertNotNull(fallback)
        assertEquals("img1.jpg", fallback!!.name)
    }

    @Test fun stateJsonRoundTripPreservesMetadataAndHistory() {
        val file = File(tmp.newFolder("state"), "state.json")
        val state =
            WallpaperState(
                active = WallpaperMeta("/tmp/a.jpg", "chrome", "chrome:42", "city", "Google", "city_for_NTP", 12345L),
                lastRotatedAt = 12345L,
                history = listOf("bing:1", "chrome:42"),
                roundRobinIndex = 2,
            )
        WallpaperRotator.writeState(file, state)
        assertEquals(state, WallpaperRotator.readState(file))
    }

    @Test fun networkProvidersFetchAndValidateImagesOverLoopback() {
        val jpeg = fakeJpeg(4096)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        try {
            server.createContext("/HPImageArchive.aspx") { ex ->
                val body =
                    """{"images":[{"urlbase":"/th?id=OHR.TestWall","url":"/th?id=OHR.TestWall_1920x1080.jpg","title":"Test Peak","copyright":"Bing Test"}]}"""
                        .toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/th") { ex ->
                ex.sendResponseHeaders(200, jpeg.size.toLong())
                ex.responseBody.use { it.write(jpeg) }
            }
            server.createContext("/cast/chromecast/home/wallpaper/collections") { ex ->
                val entry =
                    ByteArrayOutputStream().apply {
                        write(WallpaperProtobuf.encodeString(1, "city_for_NTP"))
                        write(WallpaperProtobuf.encodeString(2, "City"))
                    }.toByteArray()
                val body = pbFieldBytes(1, entry)
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/cast/chromecast/home/wallpaper/collection-images") { ex ->
                val img =
                    ByteArrayOutputStream().apply {
                        write(pbFieldFixed64(1, 555L))
                        write(WallpaperProtobuf.encodeString(2, "$base/chrome-photo/img"))
                        write(pbFieldBytes(4, WallpaperProtobuf.encodeString(1, "Chrome Credit")))
                    }.toByteArray()
                val body = pbFieldBytes(1, img)
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/chrome-photo") { ex ->
                ex.sendResponseHeaders(200, jpeg.size.toLong())
                ex.responseBody.use { it.write(jpeg) }
            }
            server.createContext("/_api/photos.json") { ex ->
                val body = """[{"slug":"alps-100"}]""".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/_api/alps-100.json") { ex ->
                val body = """{"id":"100","name":"Swiss Alps","region":"Valais","country":"Switzerland","attribution":"Google Earth","photoUrl":"$base/ev-photo.jpg"}""".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/ev-photo.jpg") { ex ->
                ex.sendResponseHeaders(200, jpeg.size.toLong())
                ex.responseBody.use { it.write(jpeg) }
            }
            server.createContext("/redirect") { ex ->
                ex.responseHeaders.add("Location", "$base/ev-photo.jpg")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            server.start()

            val catalogs = WallpaperCatalogCache(tmp.newFolder("catalogs"))
            val images = tmp.newFolder("net-images")

            val bingRes =
                BingWallpaperProvider(
                    BingSourceConfig(markets = listOf("zh-CN"), baseUrl = base),
                    catalogs,
                    File(images, "bing"),
                    5_000,
                ).fetch(emptySet(), Random(1))
            assertEquals("bing", bingRes.source)
            assertEquals("Test Peak", bingRes.title)
            assertTrue(WallpaperIO.isValidImageFile(bingRes.file))

            val chromeProvider =
                ChromeNtpWallpaperProvider(
                    ChromeSourceConfig(collections = listOf("all"), baseUrl = base),
                    catalogs,
                    File(images, "chrome"),
                    5_000,
                )
            val cols = chromeProvider.listCollections()
            assertEquals(listOf("city_for_NTP"), cols.map { it.id })
            val chromeRes = chromeProvider.fetch(1440, 2560, emptySet(), Random(1))
            assertEquals("chrome", chromeRes.source)
            assertEquals("Chrome Credit", chromeRes.attribution)
            assertTrue(WallpaperIO.isValidImageFile(chromeRes.file))

            val evRes =
                EarthViewWallpaperProvider(
                    EarthViewSourceConfig(baseUrl = base),
                    catalogs,
                    File(images, "earthview"),
                    5_000,
                ).fetch(emptySet(), Random(1))
            assertEquals("earthview", evRes.source)
            assertEquals("Swiss Alps", evRes.title)
            assertTrue(WallpaperIO.isValidImageFile(evRes.file))

            val customRes =
                CustomUrlWallpaperProvider(
                    CustomSourceConfig(urls = listOf("$base/redirect")),
                    File(images, "custom"),
                    5_000,
                ).fetch(Random(1))
            assertEquals("custom", customRes.source)
            assertTrue(WallpaperIO.isValidImageFile(customRes.file))
        } finally {
            server.stop(0)
        }
    }

    @Test fun cooldownPrioritizationAndForegroundTimerBackoff() {
        val now = 1_000_000L
        assertEquals(
            listOf("bing", "chrome", "earthview"),
            prioritizeReadySources(
                ordered = listOf("chrome", "earthview", "bing"),
                cooldownUntil = mapOf("chrome" to now + 60_000L, "earthview" to now + 60_000L),
                nowMs = now,
            ),
        )
        assertEquals(
            listOf("chrome", "bing"),
            prioritizeReadySources(
                ordered = listOf("chrome", "bing"),
                cooldownUntil = mapOf("chrome" to now - 1L),
                nowMs = now,
            ),
        )
        assertEquals(
            listOf("chrome", "earthview"),
            prioritizeReadySources(
                ordered = listOf("chrome", "earthview"),
                cooldownUntil = mapOf("chrome" to now + 60_000L, "earthview" to now + 60_000L),
                nowMs = now,
            ),
        )

        // When overdue and a previous auto attempt failed, respect retry backoff instead of spinning every 5s.
        assertEquals(
            300_000L,
            nextForegroundWaitMs(
                intervalMinutes = 30,
                lastRotatedAt = 0L,
                retryAfterMs = now + 300_000L,
                nowMs = now,
            ),
        )
        // When recently rotated, wait until the interval elapses.
        assertEquals(
            20 * 60_000L,
            nextForegroundWaitMs(
                intervalMinutes = 30,
                lastRotatedAt = now - 10 * 60_000L,
                retryAfterMs = 0L,
                nowMs = now,
            ),
        )
        // Overdue without backoff clamps to minWaitMs.
        assertEquals(
            5_000L,
            nextForegroundWaitMs(
                intervalMinutes = 30,
                lastRotatedAt = now - 60 * 60_000L,
                retryAfterMs = 0L,
                nowMs = now,
            ),
        )
    }

    @Test fun providersFailFastOnTransportErrorsAndLoadChromeLazily() {
        val jpeg = fakeJpeg(4096)
        // Silent stalling socket counts exact connection attempts so we prove transport errors abort after 1 try.
        val stallAttempts = AtomicInteger(0)
        val stallSockets = ArrayList<java.net.Socket>()
        val stallServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val stallAcceptor =
            Thread {
                while (!stallServer.isClosed) {
                    try {
                        val s = stallServer.accept()
                        synchronized(stallSockets) { stallSockets += s }
                        stallAttempts.incrementAndGet()
                    } catch (_: IOException) {
                        break
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        val stallBase = "http://127.0.0.1:${stallServer.localPort}"
        val catalogs = WallpaperCatalogCache(tmp.newFolder("fast-fail-catalogs"))
        val images = tmp.newFolder("fast-fail-images")

        try {
            // Pre-seed EarthView catalog with 20 slugs; transport timeout must abort on the 1st slug, not loop 16 times.
            val slugArr = JSONArray().apply { repeat(20) { i -> put("slug-$i") } }
            catalogs.write("earthview_${sha256Hex(stallBase).take(12)}.json", slugArr)
            try {
                EarthViewWallpaperProvider(
                    EarthViewSourceConfig(baseUrl = stallBase),
                    catalogs,
                    File(images, "earthview"),
                    1_000,
                ).fetch(emptySet(), Random(1))
                fail("Expected EarthView transport failure")
            } catch (_: IOException) {
                // Expected.
            }
            assertEquals(1, stallAttempts.get())

            // Chrome with 4 collections must abort after 1 transport timeout, not 4.
            stallAttempts.set(0)
            try {
                ChromeNtpWallpaperProvider(
                    ChromeSourceConfig(collections = listOf("c1", "c2", "c3", "c4"), baseUrl = stallBase),
                    catalogs,
                    File(images, "chrome-fail"),
                    1_000,
                ).fetch(1440, 2560, emptySet(), Random(1))
                fail("Expected Chrome transport failure")
            } catch (_: IOException) {
                // Expected.
            }
            assertEquals(1, stallAttempts.get())

            // Bing with 5 markets must abort after 1 transport timeout, not 5.
            stallAttempts.set(0)
            try {
                BingWallpaperProvider(
                    BingSourceConfig(markets = listOf("zh-CN", "en-US", "ja-JP", "de-DE", "en-GB"), baseUrl = stallBase),
                    catalogs,
                    File(images, "bing-fail"),
                    1_000,
                ).fetch(emptySet(), Random(1))
                fail("Expected Bing transport failure")
            } catch (_: IOException) {
                // Expected.
            }
            assertEquals(1, stallAttempts.get())
        } finally {
            try {
                stallServer.close()
            } catch (_: IOException) {
            }
            synchronized(stallSockets) {
                stallSockets.forEach {
                    try {
                        it.close()
                    } catch (_: IOException) {
                    }
                }
            }
            stallAcceptor.join(1_000)
        }

        // Verify Chrome loads only 1 collection lazily instead of fetching all 4 upfront,
        // and EarthView still retries HTTP 404 before succeeding on the next slug.
        val chromeCalls = AtomicInteger(0)
        val evCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        try {
            server.createContext("/cast/chromecast/home/wallpaper/collection-images") { ex ->
                chromeCalls.incrementAndGet()
                val img =
                    ByteArrayOutputStream().apply {
                        write(pbFieldFixed64(1, 777L))
                        write(WallpaperProtobuf.encodeString(2, "$base/photo.jpg"))
                    }.toByteArray()
                val body = pbFieldBytes(1, img)
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/_api/photos.json") { ex ->
                val body = """[{"slug":"missing"},{"slug":"good"}]""".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/_api/missing.json") { ex ->
                evCalls.incrementAndGet()
                ex.sendResponseHeaders(404, -1)
                ex.close()
            }
            server.createContext("/_api/good.json") { ex ->
                evCalls.incrementAndGet()
                val body = """{"id":"2","name":"Good","photoUrl":"$base/photo.jpg"}""".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/photo.jpg") { ex ->
                ex.sendResponseHeaders(200, jpeg.size.toLong())
                ex.responseBody.use { it.write(jpeg) }
            }
            server.start()

            ChromeNtpWallpaperProvider(
                ChromeSourceConfig(collections = listOf("c1", "c2", "c3", "c4"), baseUrl = base),
                catalogs,
                File(images, "chrome"),
                5_000,
            ).fetch(1440, 2560, emptySet(), Random(1))
            assertEquals(1, chromeCalls.get())

            val ev =
                EarthViewWallpaperProvider(
                    EarthViewSourceConfig(baseUrl = base),
                    catalogs,
                    File(images, "earthview-ok"),
                    5_000,
                ).fetch(emptySet(), Random(2))
            assertEquals("Good", ev.title)
            assertTrue(evCalls.get() in 1..2)
        } finally {
            server.stop(0)
        }
    }

    @Test fun httpFetchRespectsHeaderTimeoutAndCancellation() {
        val secondAccepted = CountDownLatch(2)
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val sockets = ArrayList<java.net.Socket>()
        val acceptor =
            Thread {
                while (!server.isClosed) {
                    try {
                        val s = server.accept()
                        synchronized(sockets) { sockets += s }
                        secondAccepted.countDown()
                    } catch (_: IOException) {
                        break
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        try {
            val url = "http://127.0.0.1:${server.localPort}/hang"

            // 1. Stalled response must time out promptly via the header deadline.
            val t0 = System.nanoTime()
            try {
                WallpaperIO.httpFetch(url, timeoutMs = 1_000)
                fail("Expected SocketTimeoutException")
            } catch (_: SocketTimeoutException) {
                // Expected.
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
            assertTrue("Expected fast timeout, took ${elapsedMs}ms", elapsedMs < 4_000L)

            // 2. Cancelling FetchControl aborts an in-flight stalled request immediately.
            val control = FetchControl()
            val cancelThread =
                Thread {
                    secondAccepted.await(2, TimeUnit.SECONDS)
                    Thread.sleep(150)
                    control.cancel()
                }.apply {
                    isDaemon = true
                    start()
                }
            val c0 = System.nanoTime()
            try {
                WallpaperIO.httpFetch(url, timeoutMs = 10_000, control = control)
                fail("Expected CancellationException")
            } catch (_: CancellationException) {
                // Expected.
            }
            cancelThread.join(2_000)
            val cancelMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - c0)
            assertTrue("Expected prompt cancel, took ${cancelMs}ms", cancelMs < 3_000L)
        } finally {
            try {
                server.close()
            } catch (_: IOException) {
            }
            synchronized(sockets) {
                sockets.forEach {
                    try {
                        it.close()
                    } catch (_: IOException) {
                    }
                }
            }
            acceptor.join(1_000)
        }
    }
}
