package xyz.intiluha.thecrag.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.intiluha.thecrag.data.auth.Account
import xyz.intiluha.thecrag.data.auth.AuthApi
import xyz.intiluha.thecrag.data.auth.AuthRepository
import xyz.intiluha.thecrag.data.remote.ApiFactory
import xyz.intiluha.thecrag.data.remote.InMemoryStore
import xyz.intiluha.thecrag.data.remote.PersistentCookieJar
import xyz.intiluha.thecrag.data.remote.TheCragApi
import xyz.intiluha.thecrag.data.remote.authHttp
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.RouteFactsEditor
import xyz.intiluha.thecrag.data.repo.toRouteDetail
import xyz.intiluha.thecrag.data.remote.dto.NodeDto
import java.io.File

/** The bolts/length prompt after a tick: what counts as missing, who is asked, what is sent. */
class RouteFactsEditorTest {
    private val json = ApiFactory.json

    private fun editor(server: MockWebServer): RouteFactsEditor {
        val store = InMemoryStore().apply { put(AuthRepository.KEY, json.encodeToString(Account.serializer(), Account(9001, "Tester", 1))) }
        val jar = PersistentCookieJar(store, PersistentCookieJar.AUTH_KEY)
        val api = ApiFactory.retrofit(ApiFactory.authHttp(jar, debug = false), server.url("/").toString()).create(AuthApi::class.java)
        val nodes = NodeRepository(ApiFactory.retrofit(OkHttpClient(), server.url("/").toString()).create(TheCragApi::class.java))
        return RouteFactsEditor(api, AuthRepository(api, jar, store, json), nodes)
    }

    private fun reply(code: Int, body: String) = MockResponse().setResponseCode(code).setBody(body).addHeader("Content-Type", "application/json")

    private fun route(edit: (String) -> String = { it }) = json.decodeFromString(
        NodeDto.serializer(),
        edit(listOf(File("../docs/api-samples/route_12873151_show_all.json"), File("docs/api-samples/route_12873151_show_all.json")).first { it.exists() }.readText()),
    ).toRouteDetail()

    @Test
    fun boltsAreMissingOnlyOnSportRoutesAndLengthOnAny() {
        val editor = editor(MockWebServer())
        val full = route()
        val sport = full.copy(styleStub = "sport")
        assertFalse(editor.missing(sport.copy(bolts = 8)).any)
        assertEquals(RouteFactsEditor.Missing(bolts = true, height = false), editor.missing(sport.copy(bolts = null)))
        assertEquals(RouteFactsEditor.Missing(bolts = true, height = true), editor.missing(sport.copy(bolts = 0, height = null)))
        assertEquals(RouteFactsEditor.Missing(bolts = false, height = true), editor.missing(full.copy(styleStub = "trad", bolts = null, height = null)))
    }

    @Test
    fun editRightsAreReadOffTheValidateReply() = runBlocking {
        val server = MockWebServer().apply {
            // The two replies theCrag gave on 2026-11-29 to an account that may edit one route and not the other.
            enqueue(reply(202, """{"data":{"node":"555","submittor":"9001"}}"""))
            enqueue(reply(400, """{"data":{"node":"555","submittor":"9001"},"error":{"canError":"must be an editor or have medium karma for this crag"}}"""))
            enqueue(reply(400, """{"error":"You have insufficient access for the api endpoint","errorLabel":"insufficient-api-permissions"}"""))
            enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            start()
        }
        val editor = editor(server)
        assertTrue("accepted", editor.mayEdit(555))
        val probe = server.takeRequest()
        assertEquals("/api/route/update/validate?cookieAuth=1", probe.path)
        val data = json.parseToJsonElement(probe.body.readUtf8()).jsonObject["data"]!!.jsonObject
        assertEquals(setOf("node", "submittor"), data.keys)
        assertFalse("not an editor of this crag", editor.mayEdit(555))
        assertFalse("session refused", editor.mayEdit(555))
        assertFalse("offline", editor.mayEdit(555))
        server.shutdown()
    }

    @Test
    fun saveSendsOnlyWhatWasFilledIn() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(reply(202, """{"ok":{"uri":"/route/555"}}"""))
            enqueue(reply(500, "{}")) // the reload of the route afterwards may fail without failing the save
            start()
        }
        editor(server).save(555, bolts = 7, height = null)
        val r = server.takeRequest()
        assertEquals("/api/route/update?cookieAuth=1", r.path)
        val data = json.parseToJsonElement(r.body.readUtf8()).jsonObject["data"]!!.jsonObject
        assertEquals("555", data["node"]!!.jsonPrimitive.content)
        assertEquals("9001", data["submittor"]!!.jsonPrimitive.content)
        assertEquals("7", data["bolts"]!!.jsonPrimitive.content)
        assertTrue("heightText" !in data)
        server.shutdown()
    }

    @Test
    fun lengthIsMetresUnlessFeetAreNamed() {
        assertEquals("25", RouteFactsEditor.heightText(" 25 "))
        assertEquals("25", RouteFactsEditor.heightText("25m"))
        assertEquals("25.5", RouteFactsEditor.heightText("25,5 m"))
        assertEquals("80ft", RouteFactsEditor.heightText("80 FT"))
        assertEquals(null, RouteFactsEditor.heightText("0"))
        assertEquals(null, RouteFactsEditor.heightText("about 20"))
        assertEquals(null, RouteFactsEditor.heightText(""))
    }
}
