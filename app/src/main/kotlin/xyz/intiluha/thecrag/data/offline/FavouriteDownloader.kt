package xyz.intiluha.thecrag.data.offline

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.buffer
import okio.sink
import xyz.intiluha.thecrag.data.remote.dto.DataList
import xyz.intiluha.thecrag.data.remote.dto.DataObj
import xyz.intiluha.thecrag.data.remote.dto.NodeDto
import xyz.intiluha.thecrag.data.remote.dto.TopoDto
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.TopoMapper
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A non-2xx answer while downloading; unlike a plain [IOException] it is not worth an automatic retry. */
class DownloadHttpException(val code: Int, url: String) : IOException("HTTP $code for $url")

/**
 * Walks an area's subtree and pins every response the browse UI will ask for:
 * the area and each sub-area (`show=` detail and topos), their children listings,
 * each route (detail and topos) and every topo image. Nodes are fetched in
 * batches of [BATCH] through `/api/node/ids` and split into per-node bodies, so
 * a crag with 300 routes costs about a dozen JSON calls plus one call per image.
 * All traffic goes through the app's normal client, hence its rate limiter.
 *
 * Made for a connection that comes and goes:
 * - a request the network failed is tried again after each of [retryDelaysMs], and for as
 *   long as the attempts still bring bytes; only then does the run fail;
 * - an image keeps the part of it that has arrived ([OfflineStore.partFile]) and the next
 *   attempt, in this run or a later one, asks for the rest only (HTTP `Range`);
 * - a run that fails or is cancelled first commits what it fetched, and the next run skips
 *   what the store holds, so it continues where this one stopped.
 *
 * With `freshSince` (an Update) only bodies written at or after that time are skipped. The
 * copy from before stays in place and served until the run completes, and a later run given
 * the same time continues the Update.
 *
 * Starred areas may lie inside one another (a sector and, later, its crag). The store has one
 * body per URL, so they share it: downloading the crag fetches nothing the sector already
 * holds, and updating either renews the shared part for both. A completed run then brings the
 * relatives' lists in line with what it found, see [Run.settleRelatives], so that each stays
 * complete by itself when the other is removed.
 */
class FavouriteDownloader(
    private val http: OkHttpClient,
    private val store: OfflineStore,
    private val json: Json,
    private val retryDelaysMs: List<Long> = listOf(1_000, 3_000, 10_000),
) {
    /** [received]: bytes this run has got from the network and kept, the parts of unfinished bodies included. */
    data class Progress(val done: Int, val total: Int, val received: Long = 0)
    data class Result(val routeCount: Int, val topoCount: Int, val bytes: Long)

    suspend fun download(favId: Long, freshSince: Long?, onProgress: suspend (Progress) -> Unit): Result {
        val run = Run(favId, freshSince, onProgress)
        try {
            return run.walk()
        } catch (e: Throwable) {
            // Failed or cancelled: what was fetched is kept for the next run, on top of everything listed before.
            run.commit()
            throw e
        }
    }

    private inner class Run(val favId: Long, val freshSince: Long?, val onProgress: suspend (Progress) -> Unit) {
        /** What the favourite lists: all it listed before the run, plus what the run has fetched. */
        val entries = LinkedHashMap<String, Entry>().apply { store.manifest(favId).forEach { put(it.url, it) } }

        /** The URLs this run found the area to consist of; the rest of [entries] is dropped when it completes. */
        val used = HashSet<String>()
        var done = 0
        var total = 0
        var received = 0L

        suspend fun report() = onProgress(Progress(done, maxOf(total, done), received))
        suspend fun step() { done++; report() }
        fun commit() = store.commit(favId, entries.values)

        /** The other starred areas, to notice the ones that lie inside this one. */
        val others = store.favourites.value.mapTo(HashSet()) { it.id } - favId

        /** For each starred area met inside this one, the URLs of its subtree. */
        val shares = HashMap<Long, MutableSet<String>>()
        fun share(inside: Set<Long>, url: String) = inside.forEach { shares.getOrPut(it, ::HashSet) += url }

        /**
         * The entry of [url] when it needs no fetching: listed here or by another starred area,
         * stored, and for an Update written since it began. Null when it has to be fetched.
         */
        fun held(url: String): Entry? {
            val entry = entries[url] ?: store.entry(url) ?: return null
            val file = store.file(url)
            return entry.takeIf { file.exists() && (freshSince == null || file.lastModified() >= freshSince) }
        }

        fun pin(entry: Entry) { entries[entry.url] = entry; used += entry.url }

        suspend fun walk(): Result {
            val areaKeys = listOf(OfflineKeys::area, OfflineKeys::topos)
            val routeKeys = listOf(OfflineKeys::route, OfflineKeys::topos)
            // Both remember which starred areas inside this one they belong to (see [shares]).
            val images = LinkedHashMap<String, MutableSet<Long>>()
            val routeIds = LinkedHashMap<Long, Set<Long>>()

            val root = nodes(listOf(favId), AREA_BATCH_SHOW, areaKeys).firstOrNull()
                ?: throw IOException("Area $favId not found")
            step()
            val pending = ArrayDeque(listOf(root to emptySet<Long>()))
            while (pending.isNotEmpty()) {
                val (area, outer) = pending.removeFirst()
                val inside = if (area.id in others) outer + area.id else outer
                areaKeys.forEach { share(inside, it(area.id)) }
                area.topos.forEach { t -> imageUrls(t).forEach { images.getOrPut(it, ::HashSet) += inside } }
                val children = list(OfflineKeys.childAreas(area.id))
                share(inside, OfflineKeys.childAreas(area.id))
                step()
                if (NodeRepository.mayHaveRoutes(area)) {
                    list(OfflineKeys.childRoutes(area.id)).forEach { routeIds.getOrPut(it.id) { inside } }
                    share(inside, OfflineKeys.childRoutes(area.id))
                    step()
                }
                if (children.isNotEmpty()) {
                    total += children.size * 2
                    children.chunked(BATCH).forEach { chunk ->
                        val detailed = nodes(chunk.map { it.id }, AREA_BATCH_SHOW, areaKeys).associateBy { it.id }
                        chunk.forEach { pending += (detailed[it.id] ?: it) to inside }
                        step()
                    }
                }
                commit()
            }

            val chunks = routeIds.keys.toList().chunked(BATCH)
            total = done + chunks.size
            chunks.forEach { chunk ->
                nodes(chunk, ROUTE_BATCH_SHOW, routeKeys).forEach { r ->
                    val inside = routeIds[r.id].orEmpty()
                    routeKeys.forEach { share(inside, it(r.id)) }
                    r.topos.forEach { t -> imageUrls(t).forEach { images.getOrPut(it, ::HashSet) += inside } }
                }
                step()
                commit()
            }

            total = done + images.size
            images.keys.forEachIndexed { i, url ->
                pin(held(url) ?: image(url))
                share(images.getValue(url), url)
                step()
                if (i % 10 == 9) commit()
            }
            store.commit(favId, entries.values.filter { it.url in used })
            settleRelatives(routeIds, images)
            return Result(routeIds.size, images.size, store.bytesOf(favId))
        }

        /**
         * After a complete run, the other starred areas that overlap this one:
         * - one inside it gets the list of its subtree as this run found it, which is what a run
         *   of its own would have produced, and after an Update the Update's date as well. Unless
         *   it is itself unfinished: its own run will then find nearly everything in the store;
         * - one around it gains what this run lists, so that what is new here (a route added
         *   since) stays on the device when this area is unstarred. What this run dropped it
         *   keeps until its own Update.
         */
        private fun settleRelatives(routeIds: Map<Long, Set<Long>>, images: Map<String, Set<Long>>) {
            val mine = entries.values.filter { it.url in used }
            val rootKey = OfflineKeys.area(favId)
            for (other in store.favourites.value) {
                if (other.id == favId) continue
                val subtree = shares[other.id]
                if (subtree != null) {
                    if (other.status != FavouriteStatus.READY || other.refreshSince != null) continue
                    store.commit(other.id, mine.filter { it.url in subtree })
                    store.update(other.id) { f ->
                        f.copy(
                            routeCount = routeIds.values.count { other.id in it },
                            topoCount = images.values.count { other.id in it },
                            bytes = store.bytesOf(other.id),
                            updatedAt = if (freshSince != null) System.currentTimeMillis() else f.updatedAt,
                        )
                    }
                } else if (store.manifest(other.id).any { it.url == rootKey }) {
                    store.commit(other.id, store.manifest(other.id) + mine)
                    store.update(other.id) { it.copy(bytes = store.bytesOf(other.id)) }
                }
            }
        }

        /** A children listing, from the store when allowed, else fetched and pinned. */
        private suspend fun list(url: String): List<NodeDto> {
            val kept = held(url)
            val stored = kept?.let { store.read(url) }
            val bytes = stored ?: fetch(url).also { pin(store.put(url, it, JSON)) }
            if (stored != null) pin(kept)
            return json.decodeFromString(DataList.serializer(NodeDto.serializer()), bytes.decodeToString()).data
        }

        /**
         * The nodes [ids], each pinned under every key in [keys] as a `{"data": node}`
         * body. One batch request unless the store already holds all of them.
         */
        private suspend fun nodes(ids: List<Long>, show: List<String>, keys: List<(Long) -> String>): List<NodeDto> {
            if (ids.isEmpty()) return emptyList()
            val kept = ids.flatMap { id -> keys.map { k -> held(k(id)) } }
            if (kept.all { it != null }) {
                kept.forEach { pin(it!!) }
                // The detail body may have been refreshed by the UI without `show=topo`; topos live under their own key.
                return ids.mapNotNull { id ->
                    val detail = stored(keys.first()(id)) ?: return@mapNotNull null
                    val topos = if (keys.size > 1) stored(keys.last()(id))?.topos ?: detail.topos else detail.topos
                    detail.copy(topos = topos)
                }
            }
            val body = fetch(OfflineKeys.batch(ids, show)).decodeToString()
            val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return emptyList()
            return data.mapNotNull { el ->
                val id = el.idOrNull() ?: return@mapNotNull null
                val single = """{"data":$el}""".encodeToByteArray()
                keys.forEach { k -> pin(store.put(k(id), single, JSON)) }
                json.decodeFromJsonElement(NodeDto.serializer(), el)
            }
        }

        /** A whole body in memory: the JSON answers, small and not worth resuming. */
        private suspend fun fetch(url: String): ByteArray = retrying {
            request(url).await { res ->
                val body = res.body
                if (!res.isSuccessful || body == null) throw DownloadHttpException(res.code, url)
                body.bytes()
            }.also { received += it.size }
        }

        /**
         * An image, streamed into its [OfflineStore.partFile]. What a broken transfer leaves there is
         * continued with a `Range` request; the URL names the photo by its hash, so the bytes behind
         * it do not change in between. A server that answers with the whole body (200) starts it over.
         */
        private suspend fun image(url: String): Entry = retrying {
            val part = store.partFile(url)
            val have = part.length()
            val request = request(url) {
                // OkHttp would otherwise ask for gzip, and offsets into a compressed body are no use.
                header("Accept-Encoding", "identity")
                if (have > 0) header("Range", "bytes=$have-")
            }
            // The attempt takes the part from [base] (0 when the server starts the body over) to [size].
            var base = have
            var size = have
            var complete = false
            try {
                request.await { res ->
                    val body = res.body
                    val continues = res.code == 206 && res.header("Content-Range")?.startsWith("bytes $have-") == true
                    if (res.code == 416 || (res.code == 206 && !continues)) {
                        part.delete()
                        throw IOException("Cannot continue the partial download of $url")
                    }
                    if (!res.isSuccessful || body == null) throw DownloadHttpException(res.code, url)
                    if (!continues) { base = 0; size = 0 }
                    try {
                        part.sink(append = continues).buffer().use { it.writeAll(body.source()) }
                    } finally {
                        size = part.length()
                    }
                    store.promote(url, body.contentType()?.toString() ?: "image/jpeg").also { complete = true }
                }
            } finally {
                // A broken attempt counts only for what it left beyond the part there was: a server that
                // starts over each time and never gets further must not pass for progress.
                received += if (complete) size - base else (size - have).coerceAtLeast(0)
            }
        }

        /**
         * Runs [attempt] until it succeeds. A network failure is followed by the next of
         * [retryDelaysMs]; the count starts over whenever a failed attempt still received
         * something, since a transfer that advances will get there. A server's refusal is final.
         */
        private suspend fun <T> retrying(attempt: suspend () -> T): T {
            var failures = 0
            while (true) {
                val before = received
                try {
                    return attempt()
                } catch (e: DownloadHttpException) {
                    throw e
                } catch (e: IOException) {
                    if (received > before) { failures = 0; report() } else if (failures >= retryDelaysMs.size) throw e
                    delay(retryDelaysMs.getOrElse(failures++) { 0 })
                }
            }
        }
    }

    /** The image URL the topo view will ask for, so the pinned key matches (rotation included). */
    private fun imageUrls(dto: TopoDto): List<String> = listOfNotNull(TopoMapper.fromDto(dto)?.imageUrl())

    private fun stored(url: String): NodeDto? =
        store.read(url)?.let { json.decodeFromString(DataObj.serializer(NodeDto.serializer()), it.decodeToString()).data }

    private fun JsonElement.idOrNull(): Long? = (this as? kotlinx.serialization.json.JsonObject)?.get("id")?.jsonPrimitive?.content?.toLongOrNull()

    private fun request(url: String, more: Request.Builder.() -> Unit = {}): Call = http.newCall(
        Request.Builder()
            .url(url)
            .cacheControl(CacheControl.Builder().noCache().noStore().build())
            .tag(OfflineDownload::class.java, OfflineDownload)
            .apply(more)
            .build(),
    )

    /**
     * Runs the call and [read]s its response on OkHttp's thread, so that cancelling the
     * coroutine also breaks off a body that is still arriving.
     */
    private suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { cont ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use(read)
                } catch (e: Throwable) {
                    cont.resumeWithException(e)
                    return
                }
                cont.resume(result)
            }
        })
        cont.invokeOnCancellation { cancel() }
    }

    companion object {
        const val BATCH = 50
        private const val JSON = "application/json"
        /** Superset of the per-node `show` lists, so one batch body serves both the detail and the topo key. */
        val AREA_BATCH_SHOW = (NodeRepository.AREA_SHOW + "topo").distinct()
        val ROUTE_BATCH_SHOW = (NodeRepository.ROUTE_SHOW + "topo").distinct()
    }
}
