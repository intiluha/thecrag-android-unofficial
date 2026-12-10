package xyz.intiluha.thecrag.data

import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.intiluha.thecrag.data.offline.FavouriteDownloader
import xyz.intiluha.thecrag.data.offline.FavouriteStatus
import xyz.intiluha.thecrag.data.offline.OfflineInterceptor
import xyz.intiluha.thecrag.data.offline.OfflineKeys
import xyz.intiluha.thecrag.data.offline.OfflineStore
import xyz.intiluha.thecrag.data.offline.Favourite
import xyz.intiluha.thecrag.data.remote.ApiFactory
import xyz.intiluha.thecrag.data.remote.InMemoryStore
import xyz.intiluha.thecrag.data.remote.NO_CACHE
import xyz.intiluha.thecrag.data.remote.PersistentCookieJar
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.TopoRepository
import java.io.IOException
import java.nio.file.Files

/**
 * A crag (id 100) with one direct route (1), one sector (200) with routes 2 and 3,
 * a topo on the crag and one on route 2. After the download the browse
 * repositories must answer with the server gone.
 */
class FavouriteDownloaderTest {
    private val h1 = "1111111111111111111111111111111111111111"
    private val h2 = "2222222222222222222222222222222222222222"

    private fun topo(id: Int, hash: String) = """{"id":$id,"hashID":"$hash","origWidth":800,"origHeight":600,"objects":[]}"""
    private fun area(id: Long, name: String, subType: String, subAreas: Int, routes: Int, topos: String = "") =
        """{"id":"$id","name":"$name","type":"area","subType":"$subType","subAreaCount":$subAreas,"numberRoutes":$routes,"numberTopos":1,"topos":[$topos]}"""
    private fun route(id: Long, topos: String = "") =
        """{"id":$id,"name":"R$id","type":"route","grade":"6a","gradeBand":3,"topos":[$topos]}"""

    private val dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val json = MockResponse().addHeader("Content-Type", "application/json")
            // The client appends cookieAuth=1 to every /api/ call; match on the path without it.
            val path = request.path?.replace(Regex("""[?&]cookieAuth=1$"""), "")
            return when (path) {
                "/api/node/ids?id=100&show=ancestors,info,location,topo" -> json.setBody("""{"data":[${area(100, "Crag", "Crag", 1, 3, topo(1, h1))}]}""")
                "/api/node/id/100/children/area" -> json.setBody("""{"data":[${area(200, "Sector", "Sector", 0, 2)}]}""")
                "/api/node/id/100/children/route" -> json.setBody("""{"data":[${route(1)}]}""")
                "/api/node/ids?id=200&show=ancestors,info,location,topo" -> json.setBody("""{"data":[${area(200, "Sector", "Sector", 0, 2)}]}""")
                "/api/node/id/200/children/area" -> json.setBody("""{"data":[]}""")
                "/api/node/id/200/children/route" -> json.setBody("""{"data":[${route(2)},${route(3)}]}""")
                "/api/node/ids?id=2,3&show=ancestors,info,topo" -> json.setBody("""{"data":[${route(2, topo(2, h2))},${route(3)}]}""")
                "/api/node/ids?id=1,2,3&show=ancestors,info,topo" -> json.setBody("""{"data":[${route(1)},${route(2, topo(2, h2))},${route(3)}]}""")
                "/api/node/id/100?show=ancestors&show=info&show=location" -> json.setBody("""{"data":${area(100, "Crag renamed", "Crag", 1, 3)}}""")
                "/1200x/11/11/$h1" -> MockResponse().addHeader("Content-Type", "image/jpeg").setBody("JPEG1")
                "/1200x/22/22/$h2" -> MockResponse().addHeader("Content-Type", "image/jpeg").setBody("JPEG2")
                else -> MockResponse().setResponseCode(404).setBody("no route for ${request.path}")
            }
        }
    }

    private fun client(server: MockWebServer, store: OfflineStore): OkHttpClient {
        val jar = PersistentCookieJar(InMemoryStore())
        val thecrag = HttpUrl.Builder().scheme("https").host("www.thecrag.com").build()
        jar.saveFromResponse(thecrag, listOf(Cookie.parse(thecrag, "ApacheSessionID=abc; Path=/; Max-Age=86400")!!))
        val base = ApiFactory.okHttp(jar, null, debug = false, offline = store)
        // Appended after the offline interceptor, so pinned keys are matched on the real thecrag URLs.
        return base.newBuilder().addInterceptor { chain ->
            val url = chain.request().url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
            chain.proceed(chain.request().newBuilder().url(url).build())
        }.build()
    }

    @Test
    fun pinnedContentIsServedWhenTheLoginHasExpired() = runBlocking {
        val server = MockWebServer().apply { dispatcher = this@FavouriteDownloaderTest.dispatcher; start() }
        val store = OfflineStore(Files.createTempDirectory("offline").toFile(), ApiFactory.json)
        store.upsert(Favourite(100, "Crag", "Crag", 3, 1, addedAt = 1))
        FavouriteDownloader(client(server, store), store, ApiFactory.json).download(100, freshSince = null) { }

        // Now theCrag treats the stored login cookie as no login at all (HTTP 400 insufficient access).
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(400)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"error":"You have insufficient access","errorLabel":"insufficient-api-permissions"}""")
        }
        var expired = 0
        val jar = PersistentCookieJar(InMemoryStore())
        val thecrag = HttpUrl.Builder().scheme("https").host("www.thecrag.com").build()
        jar.saveFromResponse(thecrag, listOf(Cookie.parse(thecrag, "ApacheSessionID=stale; Path=/; Max-Age=86400")!!))
        val http = ApiFactory.okHttp(jar, null, debug = false, offline = store, loggedIn = { true }, onExpired = { expired++ })
            .newBuilder().addInterceptor { chain ->
                val url = chain.request().url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
                chain.proceed(chain.request().newBuilder().url(url).build())
            }.build()
        val api = ApiFactory.api(ApiFactory.retrofit(http))
        val nodes = NodeRepository(api)
        assertEquals("Crag", nodes.area(100).name)
        assertEquals(listOf("R2", "R3"), nodes.area(200).routes.map { it.name })
        assertEquals("R2", nodes.route(2).name)
        assertEquals(1, TopoRepository(api).toposFor(2).size)
        assertEquals("nothing pinned was asked from the network", 0, expired)
        // An explicit refresh of a pinned page reaches the server, is refused, and the pinned copy is shown.
        assertEquals("Crag", api.node(100L, NodeRepository.AREA_SHOW, cacheControl = NO_CACHE).data.name)
        assertEquals(1, expired)
        // Something outside the starred area does fail, and the app learns the login is gone.
        assertTrue(runCatching { nodes.route(999) }.exceptionOrNull() is retrofit2.HttpException)
        assertEquals(2, expired)
        server.shutdown()
    }

    @Test
    fun downloadsSubtreeThenServesItWithoutNetwork() = runBlocking {
        val server = MockWebServer().apply { dispatcher = this@FavouriteDownloaderTest.dispatcher; start() }
        val store = OfflineStore(Files.createTempDirectory("offline").toFile(), ApiFactory.json)
        store.upsert(Favourite(100, "Crag", "Crag", 3, 1, addedAt = 1))
        val http = client(server, store)
        val downloader = FavouriteDownloader(http, store, ApiFactory.json)

        val progress = ArrayList<Pair<Int, Int>>()
        val result = downloader.download(100, freshSince = null) { progress += it.done to it.total }
        assertEquals(3, result.routeCount)
        assertEquals(2, result.topoCount)
        assertEquals("1 root batch, 2 crag listings, 1 sector batch, 2 sector listings, 1 route batch, 2 images", 9, server.requestCount)
        assertEquals(9, progress.last().first)
        assertEquals(progress.last().first, progress.last().second)
        assertTrue(result.bytes > 0)

        // An explicit refresh of a pinned page goes to the network and updates the pinned copy.
        val api = ApiFactory.api(ApiFactory.retrofit(http))
        assertEquals("Crag renamed", api.node(100L, NodeRepository.AREA_SHOW, cacheControl = NO_CACHE).data.name)
        assertEquals(10, server.requestCount)
        assertTrue(store.read(OfflineKeys.area(100))!!.decodeToString().contains("Crag renamed"))

        server.shutdown()

        val nodes = NodeRepository(api)
        val crag = nodes.area(100)
        assertEquals("Crag renamed", crag.name)
        assertEquals(listOf("Sector"), crag.subAreas.map { it.name })
        assertEquals(listOf("R1"), crag.routes.map { it.name })
        assertEquals(listOf("R2", "R3"), nodes.area(200).routes.map { it.name })
        assertEquals("R2", nodes.route(2).name)
        val topos = TopoRepository(api)
        assertEquals(1, topos.toposFor(2).size)
        assertEquals(h2, topos.toposFor(2).single().hashId)
        assertEquals(0, topos.toposFor(3).size)
        http.newCall(Request.Builder().url(OfflineKeys.image(h2)).build()).execute().use {
            assertEquals("store", it.header(OfflineInterceptor.HEADER))
            assertEquals("JPEG2", it.body!!.string())
        }

        // A second run without refresh needs nothing from the (dead) network.
        val again = downloader.download(100, freshSince = null) { }
        assertEquals(3, again.routeCount)
        assertEquals(2, again.topoCount)
    }

    /** The usual answers, except that [broken] decides which requests the "network" fails, and how. */
    private fun flaky(broken: (RecordedRequest) -> MockResponse?) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = broken(request) ?: dispatcher.dispatch(request)
    }

    /** The connection dies in the middle of the body, which OkHttp does not quietly retry (the tests count requests). */
    private fun dropped() = MockResponse().setBody("x".repeat(1000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
    private val image2 = "/1200x/22/22/$h2"

    @Test
    fun aFailedRunKeepsWhatItFetchedAndTheNextOneFetchesOnlyTheRest() = runBlocking {
        val server = MockWebServer().apply { dispatcher = flaky { if (it.path == image2) dropped() else null }; start() }
        val store = OfflineStore(Files.createTempDirectory("offline").toFile(), ApiFactory.json)
        store.upsert(Favourite(100, "Crag", "Crag", 3, 1, addedAt = 1))
        val downloader = FavouriteDownloader(client(server, store), store, ApiFactory.json, retryDelaysMs = emptyList())

        assertTrue(runCatching { downloader.download(100, freshSince = null) { } }.exceptionOrNull() is IOException)
        assertEquals("the second image is asked for twice: the first attempt left a part, which earns one more", 10, server.requestCount)
        assertNotNull("the image before the failure is kept", store.entry(OfflineKeys.image(h1)))
        assertNull(store.entry(OfflineKeys.image(h2)))

        server.dispatcher = dispatcher
        val progress = ArrayList<FavouriteDownloader.Progress>()
        val result = downloader.download(100, freshSince = null) { progress += it }
        assertEquals("only the missing image is asked for", 11, server.requestCount)
        assertEquals(2, result.topoCount)
        assertEquals("JPEG2", store.read(OfflineKeys.image(h2))!!.decodeToString())
        assertEquals(9, progress.last().done)
        assertEquals(5L, progress.last().received)
        server.shutdown()
    }

    @Test
    fun aRequestTheNetworkFailsIsTriedAgainWithinTheRun() = runBlocking {
        var failures = 2
        val server = MockWebServer().apply {
            dispatcher = flaky { if (it.path!!.startsWith("/api/node/id/200/children/route") && failures-- > 0) dropped() else null }
            start()
        }
        val store = OfflineStore(Files.createTempDirectory("offline").toFile(), ApiFactory.json)
        store.upsert(Favourite(100, "Crag", "Crag", 3, 1, addedAt = 1))
        val result = FavouriteDownloader(client(server, store), store, ApiFactory.json, retryDelaysMs = listOf(0, 0))
            .download(100, freshSince = null) { }
        assertEquals(3, result.routeCount)
        assertEquals(11, server.requestCount)
        server.shutdown()
    }

    @Test
    fun anImageCutOffMidwayIsContinuedFromWhatArrived() = runBlocking {
        val jpeg = ByteArray(300_000) { (it * 31 % 251).toByte() }
        val ranges = ArrayList<String?>()
        val server = MockWebServer().apply {
            dispatcher = flaky { request ->
                if (request.path != image2) return@flaky null
                val range = request.getHeader("Range").also { ranges += it }
                val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                val response = MockResponse().addHeader("Content-Type", "image/jpeg")
                    .setBody(Buffer().write(jpeg, from, jpeg.size - from))
                if (range != null) response.setResponseCode(206).addHeader("Content-Range", "bytes $from-${jpeg.size - 1}/${jpeg.size}")
                when (ranges.size) {
                    // The connection dies halfway through the first and the third answer; the second is a refusal, which ends a run.
                    1, 3 -> response.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                    2 -> MockResponse().setResponseCode(503)
                    else -> response
                }
            }
            start()
        }
        val store = OfflineStore(Files.createTempDirectory("offline").toFile(), ApiFactory.json)
        store.upsert(Favourite(100, "Crag", "Crag", 3, 1, addedAt = 1))
        val downloader = FavouriteDownloader(client(server, store), store, ApiFactory.json, retryDelaysMs = emptyList())

        // No delays to wait out, and still the cut is followed by a second request: the first one brought something.
        assertTrue(runCatching { downloader.download(100, freshSince = null) { } }.exceptionOrNull() is IOException)
        val kept = store.partFile(OfflineKeys.image(h2)).length()
        assertTrue("part of the image is kept: $kept", kept in 1 until jpeg.size)
        assertEquals(listOf(null, "bytes=$kept-"), ranges)

        // The next run continues the part, through another cut.
        var received = 0L
        downloader.download(100, freshSince = null) { received = it.received }
        assertEquals("bytes=$kept-", ranges[2])
        assertEquals(4, ranges.size)
        assertTrue("each request asks for less: $ranges", ranges[3]!!.removePrefix("bytes=").removeSuffix("-").toLong() > kept)
        assertTrue(jpeg.contentEquals(store.read(OfflineKeys.image(h2))!!))
        assertEquals("the second run received just what the first had not", jpeg.size - kept, received)
        assertFalse(store.partFile(OfflineKeys.image(h2)).exists())
        server.shutdown()
    }

    @Test
    fun anInterruptedUpdateKeepsTheOldCopyAndIsContinued() = runBlocking {
        val server = MockWebServer().apply { dispatcher = this@FavouriteDownloaderTest.dispatcher; start() }
        val store = OfflineStore(Files.createTempDirectory("offline").toFile(), ApiFactory.json)
        store.upsert(Favourite(100, "Crag", "Crag", 3, 1, addedAt = 1))
        val downloader = FavouriteDownloader(client(server, store), store, ApiFactory.json, retryDelaysMs = emptyList())
        downloader.download(100, freshSince = null) { }
        val stale = "https://www.thecrag.com/api/node/id/999/children/area"
        store.commit(100, store.manifest(100) + store.put(stale, "{}".toByteArray(), "application/json"))
        store.manifest(100).forEach { store.file(it.url).setLastModified(1_000_000) }
        assertEquals(9, server.requestCount)

        // The Update gets as far as the second image.
        val since = System.currentTimeMillis() - 1000
        server.dispatcher = flaky { if (it.path == image2) dropped() else null }
        assertTrue(runCatching { downloader.download(100, since) { } }.exceptionOrNull() is IOException)
        assertEquals("all nine again, the image twice", 19, server.requestCount)
        assertNotNull("the copy from before is still served", store.entry(OfflineKeys.image(h2)))
        assertNotNull(store.entry(stale))

        // Continued, it fetches the second image and nothing a second time.
        server.dispatcher = dispatcher
        downloader.download(100, since) { }
        assertEquals(20, server.requestCount)
        assertTrue(store.file(OfflineKeys.image(h2)).lastModified() >= since)
        assertNull("what the area no longer has is dropped once the Update is complete", store.entry(stale))
        assertFalse(store.file(stale).exists())
        server.shutdown()
    }

    /** The sector (200) is starred first, then the crag (100) around it. */
    @Test
    fun aStarredAreaInsideAnotherSharesItsCopyAndBothStayComplete() = runBlocking {
        val server = MockWebServer().apply { dispatcher = this@FavouriteDownloaderTest.dispatcher; start() }
        val store = OfflineStore(Files.createTempDirectory("offline").toFile(), ApiFactory.json)
        val downloader = FavouriteDownloader(client(server, store), store, ApiFactory.json, retryDelaysMs = emptyList())
        store.upsert(Favourite(200, "Sector", "Sector", 2, 1, addedAt = 1))
        downloader.download(200, freshSince = null) { }
        store.update(200) { it.copy(status = FavouriteStatus.READY, updatedAt = 5) }
        assertEquals("sector batch, 2 listings, route batch, image", 5, server.requestCount)

        // The crag fetches only what the sector does not hold. The route batch is one request, so it comes whole.
        store.upsert(Favourite(100, "Crag", "Crag", 3, 1, addedAt = 2))
        val crag = downloader.download(100, freshSince = null) { }
        store.update(100) { it.copy(status = FavouriteStatus.READY) }
        assertEquals("crag batch, 2 crag listings, route batch, crag image", 10, server.requestCount)
        assertEquals(3, crag.routeCount)
        assertEquals("not updated: its copy was only reused", 5L, store.favourite(200)!!.updatedAt)

        // The sector is updated alone and has gained route 4: the crag lists it too, so it survives the sector's removal.
        store.manifest(100).forEach { store.file(it.url).setLastModified(1_000_000) }
        server.dispatcher = flaky { request ->
            val json = MockResponse().addHeader("Content-Type", "application/json")
            when (request.path?.replace(Regex("""[?&]cookieAuth=1$"""), "")) {
                "/api/node/id/200/children/route" -> json.setBody("""{"data":[${route(2)},${route(3)},${route(4)}]}""")
                "/api/node/ids?id=2,3,4&show=ancestors,info,topo" -> json.setBody("""{"data":[${route(2, topo(2, h2))},${route(3)},${route(4)}]}""")
                else -> null
            }
        }
        downloader.download(200, System.currentTimeMillis() - 1000) { }
        assertEquals(15, server.requestCount)
        assertTrue(store.manifest(100).any { it.url == OfflineKeys.route(4) })
        assertTrue("the crag shows the sector's new listing", store.read(OfflineKeys.childRoutes(200))!!.decodeToString().contains("R4"))

        // The crag is updated: that renews the sector as well, whose list is again exactly its subtree.
        server.dispatcher = dispatcher
        store.manifest(100).forEach { store.file(it.url).setLastModified(1_000_000) }
        val before = System.currentTimeMillis()
        downloader.download(100, before - 1000) { }
        val sector = store.favourite(200)!!
        assertTrue(sector.updatedAt!! >= before)
        assertEquals(2, sector.routeCount)
        assertEquals(1, sector.topoCount)
        assertEquals(
            setOf(
                OfflineKeys.area(200), OfflineKeys.topos(200), OfflineKeys.childAreas(200), OfflineKeys.childRoutes(200),
                OfflineKeys.route(2), OfflineKeys.topos(2), OfflineKeys.route(3), OfflineKeys.topos(3), OfflineKeys.image(h2),
            ),
            store.manifest(200).mapTo(HashSet()) { it.url },
        )
        assertNull("route 4 is gone from both", store.entry(OfflineKeys.route(4)))

        // Either can go without taking the other's copy along.
        store.remove(100)
        assertNotNull(store.entry(OfflineKeys.image(h2)))
        assertNull(store.entry(OfflineKeys.image(h1)))
        server.shutdown()
    }
}
