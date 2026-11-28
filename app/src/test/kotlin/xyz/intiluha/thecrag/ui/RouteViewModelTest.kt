package xyz.intiluha.thecrag.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.intiluha.thecrag.data.remote.ApiFactory
import xyz.intiluha.thecrag.data.remote.InMemoryStore
import xyz.intiluha.thecrag.data.remote.TheCragApi
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.RecentStore
import xyz.intiluha.thecrag.data.repo.TopoRepository
import xyz.intiluha.thecrag.domain.Topo
import xyz.intiluha.thecrag.ui.common.UiState
import xyz.intiluha.thecrag.ui.route.RouteViewModel
import java.io.File
import java.util.concurrent.TimeUnit

/** Swapping the route of a route page in place: the topos on screen stay up, Back walks the routes left. */
@OptIn(ExperimentalCoroutinesApi::class)
class RouteViewModelTest {
    private val first = 12873151L
    private val server = MockWebServer()

    private fun sample(name: String) =
        listOf(File("../docs/api-samples/$name"), File("docs/api-samples/$name")).first { it.exists() }.readText()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // The route sample is the bare node; the topo sample is the whole reply.
        val route = """{"data":${sample("route_12873151_show_all.json")}}"""
        val topo = sample("route_12873151_show_topo.json")
        // Every answer is late, so what the page shows while it waits can be looked at.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setBody(if (request.path!!.contains("topo")) topo else route)
                    .addHeader("Content-Type", "application/json").setBodyDelay(300, TimeUnit.MILLISECONDS)
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    private var vm: RouteViewModel? = null

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("timed out waiting for $what: state ${vm?.state?.value.toString().take(300)}, topos ${vm?.topos?.value.toString().take(300)}", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
    }

    private fun topos(vm: RouteViewModel): List<Topo> = (vm.topos.value as? UiState.Ready)?.value.orEmpty()

    @Test
    fun tappingAnotherRouteKeepsItsTopoUpAndBackReturns() {
        val api = ApiFactory.retrofit(OkHttpClient(), server.url("/").toString()).create(TheCragApi::class.java)
        val vm = RouteViewModel(NodeRepository(api), TopoRepository(api), RecentStore(InMemoryStore(), ApiFactory.json), first).also { this.vm = it }
        await("the first route and its topos") { vm.state.value is UiState.Ready && topos(vm).isNotEmpty() }
        assertFalse(vm.hasTrail.value)
        val shared = topos(vm).first { t -> t.routes.any { it.id != first } }
        val other = shared.routes.first { it.id != first }.id

        vm.show(other)
        // At once, before theCrag has answered anything about the other route:
        assertEquals(other, vm.routeId.value)
        assertTrue(vm.state.value is UiState.Loading)
        assertTrue("the topo that draws the tapped route stays on screen", topos(vm).any { it.id == shared.id })
        assertTrue(topos(vm).all { t -> t.routes.any { it.id == other } })
        assertTrue(vm.hasTrail.value)
        await("the other route") { vm.state.value is UiState.Ready }

        // Back: the first route is remembered, so the page is whole again without a request.
        assertTrue(vm.back())
        assertEquals(first, vm.routeId.value)
        assertTrue(vm.state.value is UiState.Ready)
        assertTrue(topos(vm).any { it.id == shared.id })
        assertFalse(vm.hasTrail.value)
        assertFalse("nothing left to go back to: Back leaves the screen", vm.back())
    }
}
