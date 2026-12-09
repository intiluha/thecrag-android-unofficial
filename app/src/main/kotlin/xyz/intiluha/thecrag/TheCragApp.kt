package xyz.intiluha.thecrag

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient
import xyz.intiluha.thecrag.data.auth.AuthApi
import xyz.intiluha.thecrag.data.auth.AuthRepository
import xyz.intiluha.thecrag.data.logbook.LogbookRepository
import xyz.intiluha.thecrag.data.offline.Availability
import xyz.intiluha.thecrag.data.offline.FavouriteDownloader
import xyz.intiluha.thecrag.data.offline.FavouritesRepository
import xyz.intiluha.thecrag.data.offline.OfflineStore
import xyz.intiluha.thecrag.data.remote.ApiFactory
import xyz.intiluha.thecrag.data.remote.ConnectivityMonitor
import xyz.intiluha.thecrag.data.remote.authHttp
import xyz.intiluha.thecrag.data.remote.KeyValueStore
import xyz.intiluha.thecrag.data.remote.PersistentCookieJar
import xyz.intiluha.thecrag.data.remote.TheCragApi
import xyz.intiluha.thecrag.data.repo.MapRepository
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.RecentStore
import xyz.intiluha.thecrag.data.repo.RouteFactsEditor
import xyz.intiluha.thecrag.data.repo.Settings
import xyz.intiluha.thecrag.data.repo.TopoRepository
import java.io.File

/** Hand-rolled dependency graph; small enough not to need a DI framework. */
class AppGraph(app: Application) {
    private val prefs = app.getSharedPreferences("thecrag", Context.MODE_PRIVATE)
    private val store = object : KeyValueStore {
        override fun get(key: String) = prefs.getString(key, null)
        override fun put(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    }
    // One jar for browsing and the account: since 2026-11 theCrag answers the node
    // endpoints only for logged-in sessions, so browsing has to send the login cookie.
    val cookies = PersistentCookieJar(store, PersistentCookieJar.AUTH_KEY)
    val offline = OfflineStore(File(app.filesDir, "offline"), ApiFactory.json)
    val okHttp: OkHttpClient = ApiFactory.okHttp(
        cookies, app.cacheDir, BuildConfig.DEBUG, offline,
        loggedIn = { auth.account != null },
        onExpired = { auth.markExpired() },
    )
    val api: TheCragApi = ApiFactory.api(ApiFactory.retrofit(okHttp))
    val nodes = NodeRepository(api)
    val topos = TopoRepository(api)
    val map = MapRepository(api, ApiFactory.json)
    val recents = RecentStore(store, ApiFactory.json)
    val settings = Settings(store)
    // Stage 3: starred areas, pinned in the offline store and served by OfflineInterceptor.
    val favourites = FavouritesRepository(offline, FavouriteDownloader(okHttp, offline, ApiFactory.json))
    // Network state for the Offline bar, and which nodes the device can open without one.
    val connectivity = ConnectivityMonitor(app)
    val availability = Availability(offline, okHttp.cache)

    // Stage 2: the account. Separate client (no redirects, no cache) on the same cookie jar.
    val authCookies = cookies
    val authHttp: OkHttpClient = ApiFactory.authHttp(authCookies, BuildConfig.DEBUG)
    val authApi: AuthApi = ApiFactory.retrofit(authHttp).create(AuthApi::class.java)
    val auth = AuthRepository(authApi, authCookies, store, ApiFactory.json)
    val logbook = LogbookRepository(authApi, auth, app.filesDir, ApiFactory.json)
    val routeFacts = RouteFactsEditor(authApi, auth, nodes)

    /** Drops everything fetched from theCrag except starred areas: in-memory copies and the HTTP disk cache. Blocking; call off the main thread. */
    fun clearCaches() {
        nodes.clear()
        topos.clear()
        okHttp.cache?.evictAll()
    }
}

/** Open so the screenshot tests can start it on prepared data. */
open class TheCragApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }

    override fun newImageLoader(context: coil3.PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { graph.okHttp })) }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(256L * 1024 * 1024).build() }
            .crossfade(true)
            .build()

    companion object {
        fun graph(context: Context): AppGraph = (context.applicationContext as TheCragApp).graph
    }
}
