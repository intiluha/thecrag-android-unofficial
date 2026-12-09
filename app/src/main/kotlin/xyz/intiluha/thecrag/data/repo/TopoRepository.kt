package xyz.intiluha.thecrag.data.repo

import androidx.collection.LruCache
import kotlinx.coroutines.CancellationException
import xyz.intiluha.thecrag.data.remote.NO_CACHE
import xyz.intiluha.thecrag.data.remote.ONLY_IF_CACHED
import xyz.intiluha.thecrag.data.remote.TheCragApi
import xyz.intiluha.thecrag.domain.Topo

/** Topos (image + route lines + area outlines) of an area or route, from `show=topo`. */
class TopoRepository(private val api: TheCragApi) {
    private val cache = LruCache<Long, List<Topo>>(160)

    suspend fun toposFor(id: Long, force: Boolean = false): List<Topo> {
        if (!force) cache.get(id)?.let { return it }
        val dto = api.node(id, show = TOPO_SHOW, cacheControl = if (force) NO_CACHE else null).data
        val topos = TopoMapper.order(dto.topos.mapNotNull(TopoMapper::fromDto))
        cache.put(id, topos)
        return topos
    }

    /** The topo lists of [ids] the device already holds, read into memory without the network; see [NodeRepository.warmRoutes]. */
    suspend fun warm(ids: Collection<Long>) {
        for (id in ids) {
            if (cache.get(id) != null) continue
            try {
                val dto = api.node(id, show = TOPO_SHOW, cacheControl = ONLY_IF_CACHED).data
                cache.put(id, TopoMapper.order(dto.topos.mapNotNull(TopoMapper::fromDto)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Not on the device: fetched when opened.
            }
        }
    }

    fun clear() = cache.evictAll()

    companion object {
        val TOPO_SHOW = listOf("topo")
    }
}
