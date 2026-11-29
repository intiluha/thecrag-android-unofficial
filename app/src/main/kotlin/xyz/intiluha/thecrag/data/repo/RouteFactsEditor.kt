package xyz.intiluha.thecrag.data.repo

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.intiluha.thecrag.data.auth.AuthApi
import xyz.intiluha.thecrag.data.auth.AuthRepository
import xyz.intiluha.thecrag.domain.RouteDetail

/**
 * Filling in the two facts a climber just off a route knows and theCrag may lack: the number of
 * bolts and the length. Editing is otherwise out of the app's scope; this is the one write to the
 * guide, offered after logging an ascent and only to accounts theCrag lets edit the route.
 *
 * theCrag grants edit rights per crag (karma, or an editor role), and nothing in the account or the
 * route JSON says whether the logged-in account has them. So the question is put to
 * `/api/route/update/validate`, which checks an update without writing it: an update that names
 * only the route is accepted (202) from an account that may edit it and refused (400,
 * `error.canError`: "must be an editor or have medium karma for this crag") from one that may not.
 */
class RouteFactsEditor(private val api: AuthApi, private val auth: AuthRepository, private val nodes: NodeRepository) {
    /** What [route] lacks. Bolts are asked only of sport routes: elsewhere "no bolts" is the normal state, not a gap. */
    data class Missing(val bolts: Boolean, val height: Boolean) {
        val any: Boolean get() = bolts || height
    }

    fun missing(route: RouteDetail): Missing = Missing(
        bolts = route.styleStub == "sport" && (route.bolts ?: 0) <= 0,
        height = route.height == null,
    )

    /**
     * True when theCrag would take an update of route [routeId] from this account: the empty update
     * is accepted. Any refusal means no, and so does any failure to ask (offline, logged out).
     */
    suspend fun mayEdit(routeId: Long): Boolean = try {
        "error" !in api.validateRouteUpdate(body(routeId, null, null))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /**
     * Sends the facts given (null leaves one alone) and reloads the route so the page shows them.
     * [height] is theCrag's `heightText`: metres as a bare number, or feet as `80ft`.
     */
    suspend fun save(routeId: Long, bolts: Int?, height: String?) {
        require(bolts != null || height != null) { "Nothing to save." }
        api.updateRoute(body(routeId, bolts, height))
        runCatching { nodes.route(routeId, force = true) }
    }

    private fun body(routeId: Long, bolts: Int?, height: String?): JsonObject {
        val account = auth.account ?: throw IllegalStateException("Not logged in")
        return buildJsonObject {
            put("data", buildJsonObject {
                put("node", routeId)
                put("submittor", account.id)
                bolts?.let { put("bolts", it) }
                height?.let { put("heightText", it) }
            })
        }
    }

    companion object {
        /** The typed length as `heightText`: `25`, `25m`, `25.5 m` are metres, `80ft` feet; null when it is neither. */
        fun heightText(typed: String): String? {
            val m = Regex("""(\d{1,4}(?:[.,]\d)?)\s*(m|ft)?""", RegexOption.IGNORE_CASE).matchEntire(typed.trim()) ?: return null
            val number = m.groupValues[1].replace(',', '.')
            if (number.toDouble() <= 0.0) return null
            return if (m.groupValues[2].equals("ft", ignoreCase = true)) "${number}ft" else number
        }
    }
}
