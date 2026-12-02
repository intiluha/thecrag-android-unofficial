package xyz.intiluha.thecrag.screenshots

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.request.allowHardware
import coil3.request.crossfade
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.intiluha.thecrag.TheCragApp
import xyz.intiluha.thecrag.data.auth.Account
import xyz.intiluha.thecrag.data.auth.AuthRepository
import xyz.intiluha.thecrag.data.logbook.Ascent
import xyz.intiluha.thecrag.data.logbook.TickRequest
import xyz.intiluha.thecrag.data.offline.Entry
import xyz.intiluha.thecrag.data.offline.Favourite
import xyz.intiluha.thecrag.data.offline.FavouriteStatus
import xyz.intiluha.thecrag.data.offline.OfflineKeys
import xyz.intiluha.thecrag.data.offline.OfflineStore
import xyz.intiluha.thecrag.data.remote.ApiFactory
import xyz.intiluha.thecrag.data.repo.RecentItem
import xyz.intiluha.thecrag.data.repo.RecentStore
import xyz.intiluha.thecrag.domain.NodeKind
import xyz.intiluha.thecrag.domain.WORLD_ID
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File

/**
 * The app as the screenshots show it: logged in as a made-up climber, with one crag starred and
 * so served from the device, a made-up logbook with two ticks still waiting to be sent, and a
 * list of recently opened places. Everything is written where the real app
 * keeps it (preferences, the offline store, `logbook.json`) before the app starts, so the screens
 * run unchanged and never ask theCrag for anything.
 *
 * The crag is The Flight Deck at Arapiles, from the replies kept in `docs/api-samples`. Its topo
 * photos are not in the repo: they are fetched from theCrag's image host on the first run and
 * kept under `app/build/screenshot-images`.
 */
class ScreenshotApp : TheCragApp() {
    override fun onCreate() {
        seed()
        super.onCreate()
    }

    /** Plain bitmaps, shown at once: the capture draws in software, where hardware bitmaps stay blank. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        super.newImageLoader(context).newBuilder().allowHardware(false).crossfade(false).build()

    private fun seed() {
        val json = ApiFactory.json
        // Online, so nothing is dimmed as "not on this device".
        val cm = getSystemService(ConnectivityManager::class.java)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, ShadowNetworkCapabilities.newInstance().also {
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        })
        getSharedPreferences("thecrag", Context.MODE_PRIVATE).edit()
            .putString(AuthRepository.KEY, json.encodeToString(Account.serializer(), Account(1, "Demo Climber", NOW)))
            .commit()
        getSharedPreferences("thecrag", Context.MODE_PRIVATE).edit()
            .putString(RecentStore.KEY, json.encodeToString(ListSerializer(RecentItem.serializer()), RECENT))
            .commit()
        File(filesDir, "logbook.json").writeText(json.encodeToString(ListSerializer(Ascent.serializer()), LOGBOOK))
        File(filesDir, "outbox.json").writeText(json.encodeToString(ListSerializer(TickRequest.serializer()), PENDING))

        val store = OfflineStore(File(filesDir, "offline"), json)
        val entries = ArrayList<Entry>()
        fun pin(url: String, body: ByteArray, type: String = "application/json") { entries += store.put(url, body, type) }
        fun pin(url: String, body: JsonObject) = pin(url, body.toString().encodeToByteArray())
        fun data(of: Any) = buildJsonObject { put("data", of as kotlinx.serialization.json.JsonElement) }

        val route = sample("route_12873151_show_all.json")
        val areaTopos = sample("area_11962579_show_topo.json")
        val location = sample("area_11962579_show_location_geometry.json")
        // The area as `show=ancestors,info,location` answers it, put together from three samples.
        val area = JsonObject(areaTopos - "topos" + mapOf(
            "ancestors" to JsonArray(route.getValue("ancestors").jsonArray.dropLast(1)),
            "geometry" to location.getValue("geometry"),
        ))
        val routeTopos = sample("route_12873151_show_topo.json").getValue("data").jsonObject
        pin(OfflineKeys.area(AREA), data(area))
        pin(OfflineKeys.topos(AREA), data(areaTopos))
        pin(OfflineKeys.childAreas(AREA), data(JsonArray(emptyList())))
        pin(OfflineKeys.childRoutes(AREA), sample("area_11962579_children_route_full.json"))
        pin(OfflineKeys.route(ROUTE), data(route))
        pin(OfflineKeys.topos(ROUTE), data(routeTopos))
        // A sport route theCrag has no bolt count for, as the listing gives it: the one the bolts prompt is shown on.
        val direct = sample("area_11962579_children_route_full.json").getValue("data").jsonArray
            .first { it.jsonObject.getValue("id").toString() == DIRECT.toString() }.jsonObject
        pin(OfflineKeys.route(DIRECT), data(JsonObject(direct + ("ancestors" to route.getValue("ancestors")))))
        pin(OfflineKeys.topos(DIRECT), data(routeTopos))
        // The World page: the node itself as the samples' ancestor lists carry it, and its regions.
        val world = route.getValue("ancestors").jsonArray.first().jsonObject
        pin(OfflineKeys.area(WORLD_ID), data(JsonObject(world + ("ancestors" to JsonArray(emptyList())))))
        pin(OfflineKeys.topos(WORLD_ID), data(JsonObject(world + ("topos" to JsonArray(emptyList())))))
        pin(OfflineKeys.childAreas(WORLD_ID), sample("area_7546063_children_area.json"))
        val hashes = (areaTopos.getValue("topos").jsonArray + routeTopos.getValue("topos").jsonArray)
            .map { it.jsonObject.getValue("hashID").toString().trim('"') }.distinct()
        hashes.forEach { pin(OfflineKeys.image(it), photo(it), "image/jpeg") }

        val routes = sample("area_11962579_children_route_full.json").getValue("data").jsonArray.size
        store.upsert(Favourite(AREA, "The Flight Deck", "Cliff", routes, hashes.size, addedAt = NOW, status = FavouriteStatus.READY, routeCount = routes, topoCount = hashes.size, updatedAt = NOW))
        store.commit(AREA, entries)
        store.update(AREA) { it.copy(bytes = store.bytesOf(AREA)) }
    }

    private fun sample(name: String): JsonObject =
        ApiFactory.json.parseToJsonElement(File(SAMPLES, name).readText()).jsonObject

    private fun photo(hash: String): ByteArray {
        val cached = File("build/screenshot-images", hash)
        if (!cached.exists()) {
            cached.parentFile?.mkdirs()
            OkHttpClient().newCall(Request.Builder().url(OfflineKeys.image(hash)).build()).execute().use { res ->
                check(res.isSuccessful) { "Topo photo $hash: HTTP ${res.code}" }
                cached.writeBytes(res.body!!.bytes())
            }
        }
        return cached.readBytes()
    }

    companion object {
        const val AREA = 11962579L
        const val ROUTE = 12873151L
        /** Have a Good Flight Direct Start. */
        const val DIRECT = 277863564L
        /** 2026-11-28 09:00 UTC: the "updated" date on the Offline screen. */
        const val NOW = 1795856400000L
        private val SAMPLES = File("../docs/api-samples")

        val RECENT = listOf(
            RecentItem(ROUTE, "Have A Good Flight", NodeKind.ROUTE, "25 · The Flight Deck", NOW),
            RecentItem(AREA, "The Flight Deck", NodeKind.AREA, "Cliff · Atridae", NOW - 1),
            RecentItem(11740915, "Arapiles", NodeKind.AREA, "Crag · North West", NOW - 2),
            RecentItem(2001, "Kachoong", NodeKind.ROUTE, "21 · The Northern Group", NOW - 3),
            RecentItem(2002, "Tiger Wall", NodeKind.AREA, "Cliff · Arapiles", NOW - 4),
            RecentItem(2003, "Taipan Wall", NodeKind.AREA, "Cliff · Grampians", NOW - 5),
        )

        /** Ticks logged without a connection, waiting in the outbox. */
        val PENDING = listOf(
            TickRequest(3001, "Eurydice", "trad", "onsight", "2026-11-28", "", "18", 2, "Tiger Wall", NOW, quality = "excellent"),
            TickRequest(3002, "Piccolo", "trad", "flash", "2026-11-28", "", "11", 1, "The Organ Pipes", NOW + 1),
        )

        private var nextId = 1L
        private fun ascent(date: String, name: String, grade: String, band: Int, tick: String, tickName: String, crag: String, style: String = "sport", routeId: Long? = null, quality: String? = null) =
            Ascent(nextId++, routeId ?: (1000 + nextId), name, grade, band, tick, tickName, style, date, null, crag, quality = quality, gradeScore = 276 + (grade.toInt() - 23) * 14)

        /** Made up. The first rows are routes of the starred crag, so its route list shows ticks and the Unclimbed view has something to hide. */
        val LOGBOOK = listOf(
            ascent("2026-11-21", "Have A Good Flight", "25", 4, "redpoint", "Red point", "The Flight Deck", routeId = ROUTE, quality = "classic"),
            ascent("2026-11-21", "Jet Lag", "29", 4, "dog", "Hang dog", "The Flight Deck", routeId = 12872971),
            ascent("2026-11-14", "Have A Good Flight", "25", 4, "dog", "Hang dog", "The Flight Deck", routeId = ROUTE),
            ascent("2026-11-14", "It'll Never Fly", "24", 3, "flash", "Flash", "The Flight Deck", routeId = 12873043, quality = "good"),
            ascent("2026-11-08", "Orestes", "23", 3, "onsight", "Onsight", "The Flight Deck", "trad", routeId = 12873241, quality = "classic"),
            ascent("2026-11-08", "Plimsoll Line", "22", 3, "redpoint", "Red point", "The Flight Deck", "trad", routeId = 12873403),
            ascent("2026-10-31", "Kachoong", "21", 3, "onsight", "Onsight", "The Northern Group", "trad", quality = "megaclassic"),
            ascent("2026-10-31", "Watchtower Crack", "16", 2, "onsight", "Onsight", "The Watchtower Faces", "trad"),
            ascent("2026-10-24", "Muldoon", "13", 1, "onsight", "Onsight", "The Atridae", "trad", quality = "excellent"),
            ascent("2026-10-24", "D Minor", "14", 1, "flash", "Flash", "The Organ Pipes", "trad"),
            ascent("2026-10-17", "The Bard", "12", 1, "onsight", "Onsight", "Bard Buttress", "trad", quality = "megaclassic"),
            ascent("2026-10-17", "Syrinx", "10", 1, "onsight", "Onsight", "Tiger Wall", "trad"),
            ascent("2026-10-10", "Tiptoe Ridge", "5", 1, "onsight", "Onsight", "The Pinnacle Face", "trad"),
        )
    }
}
