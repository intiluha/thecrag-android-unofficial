package xyz.intiluha.thecrag.data

import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import xyz.intiluha.thecrag.data.remote.ApiFactory
import xyz.intiluha.thecrag.data.remote.InMemoryStore
import xyz.intiluha.thecrag.data.remote.PersistentCookieJar
import xyz.intiluha.thecrag.data.remote.TheCragApi
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.TopoRepository
import java.io.IOException
import java.nio.file.Files

class WarmRoutesTest {
    /** As in `CacheTest`: a disk cache, a stored session, every request sent to [server]. */
    private fun api(server: MockWebServer): TheCragApi {
        val jar = PersistentCookieJar(InMemoryStore())
        val thecrag = HttpUrl.Builder().scheme("https").host("www.thecrag.com").build()
        jar.saveFromResponse(thecrag, listOf(Cookie.parse(thecrag, "ApacheSessionID=abc; Path=/; Max-Age=86400")!!))
        val base = ApiFactory.okHttp(jar, Files.createTempDirectory("okcache").toFile(), debug = false)
        val rewriting = base.newBuilder().addInterceptor { chain ->
            val url = chain.request().url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
            chain.proceed(chain.request().newBuilder().url(url).build())
        }.build()
        return ApiFactory.api(ApiFactory.retrofit(rewriting, server.url("/").toString()))
    }

    private fun json(body: String) = MockResponse().setBody(body).addHeader("Content-Type", "application/json")

    @Test
    fun warmingReadsWhatTheDeviceHoldsAndAsksTheNetworkForNothing() = runBlocking {
        val server = MockWebServer()
        server.enqueue(json("""{"data":{"id":5,"name":"Held","type":"route","grade":"21"}}"""))
        server.enqueue(json("""{"data":{"id":5,"name":"Held","type":"route","topos":[]}}"""))
        server.start()
        val api = api(server)
        // What an earlier visit left in the disk cache: route 5's details and topos. Route 6 was never seen.
        NodeRepository(api).route(5)
        TopoRepository(api).toposFor(5)
        assertEquals(2, server.requestCount)

        val nodes = NodeRepository(api)
        val topos = TopoRepository(api)
        nodes.warmRoutes(listOf(5L, 6L))
        topos.warm(listOf(5L, 6L))
        assertEquals("warming must not reach the server", 2, server.requestCount)

        server.shutdown()
        // Route 5 now comes from memory. Route 6 was skipped, so opening it needs the network, which is gone.
        assertEquals("Held", nodes.route(5).name)
        assertEquals(emptyList<Any>(), topos.toposFor(5))
        try {
            nodes.route(6)
            fail("route 6 was not on the device")
        } catch (e: IOException) {
            // expected
        }
    }
}
