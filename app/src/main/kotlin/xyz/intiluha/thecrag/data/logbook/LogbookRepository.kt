package xyz.intiluha.thecrag.data.logbook

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import xyz.intiluha.thecrag.data.auth.AuthApi
import xyz.intiluha.thecrag.data.auth.AuthRepository
import xyz.intiluha.thecrag.data.remote.dto.int
import xyz.intiluha.thecrag.data.remote.dto.long
import xyz.intiluha.thecrag.data.remote.dto.obj
import xyz.intiluha.thecrag.data.remote.dto.string
import java.io.File
import java.io.IOException

/**
 * The own logbook: a local copy refreshed only on request (a few paged calls),
 * plus an outbox of ticks that could not be sent. Both live as JSON files in
 * the app's private storage.
 */
class LogbookRepository(
    private val api: AuthApi,
    private val auth: AuthRepository,
    dir: File,
    private val json: Json,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pageSize: Int = 250,
) {
    private val logbookFile = File(dir, "logbook.json")
    private val outboxFile = File(dir, "outbox.json")

    private val _ascents = MutableStateFlow(load(logbookFile, Ascent.serializer()))
    val ascents: StateFlow<List<Ascent>> = _ascents
    private val _outbox = MutableStateFlow(load(outboxFile, TickRequest.serializer()))
    val outbox: StateFlow<List<TickRequest>> = _outbox
    val refreshedAt = MutableStateFlow(logbookFile.takeIf { it.exists() }?.lastModified())

    fun ascentsOf(routeId: Long): List<Ascent> = _ascents.value.filter { it.routeId == routeId }
    fun pendingFor(routeId: Long): List<TickRequest> = _outbox.value.filter { it.routeId == routeId }

    /**
     * Replaces the local copy with everything the server lists. Returns the count.
     * The reply carries no paging info, so pages are read until one comes back
     * short or adds no ascent not seen before (in case `page` were ignored).
     */
    suspend fun refresh(): Int {
        check(auth.account != null) { "Not logged in" }
        val all = LinkedHashMap<Long, Ascent>()
        var page = 1
        while (page <= MAX_PAGES) {
            val batch = AscentParser.parseList(api.ascents(page, pageSize))
            val before = all.size
            batch.forEach { all[it.id] = it }
            if (batch.size < pageSize || all.size == before) break
            page++
        }
        // The listing's route stub is not known to carry the pitch count; keep the counts learnt from the tick sheet.
        val counts = _ascents.value.mapNotNull { a -> a.routeId?.let { r -> a.routePitches?.let { r to it } } }.toMap()
        _ascents.value = all.values.map { a -> if (a.routePitches == null && a.routeId in counts) a.copy(routePitches = counts[a.routeId]) else a }
        save(logbookFile, Ascent.serializer(), _ascents.value)
        refreshedAt.value = clock()
        return _ascents.value.size
    }

    /**
     * Sends a tick. With [dryRun] the server validates without writing and the
     * reply is returned as text. A network failure (not a rejection) parks the
     * tick in the outbox for [retryOutbox].
     */
    suspend fun tick(req: TickRequest, dryRun: Boolean = false): String {
        if (dryRun) return summarize(api.validateAscent(body(req)))
        return try {
            send(req)
        } catch (e: IOException) {
            _outbox.value = _outbox.value.filterNot { it.createdAt == req.createdAt } + req
            save(outboxFile, TickRequest.serializer(), _outbox.value)
            throw e
        }
    }

    /** Tries each parked tick in order; stops at the first network failure, keeps rejections with their reason. Returns how many were sent. */
    suspend fun retryOutbox(): Int {
        var sent = 0
        for (req in _outbox.value.toList()) {
            try {
                send(req)
                sent++
                removeFromOutbox(req)
            } catch (e: IOException) {
                break
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                _outbox.value = _outbox.value.map { if (it.createdAt == req.createdAt) it.copy(error = msg) else it }
                save(outboxFile, TickRequest.serializer(), _outbox.value)
            }
        }
        return sent
    }

    private var partnerCache: List<Climber>? = null

    /**
     * Who to suggest for "climbed with": the accounts you follow and your past partners, as the
     * website's completion lists them. Fetched once per process; a failure is the caller's to swallow.
     */
    suspend fun partnerSuggestions(): List<Climber> = partnerCache ?: listOf("follow", "history")
        .flatMap { mode -> ClimberParser.parseList(api.lookupClimber("", mode)) }
        .distinctBy { it.id }
        .also { partnerCache = it }

    /** Deletes an ascent on theCrag and locally. */
    suspend fun delete(id: Long) {
        api.deleteAscent(buildJsonObject { put("data", buildJsonObject { put("ascent", id) }) })
        _ascents.value = _ascents.value.filterNot { it.id == id }
        save(logbookFile, Ascent.serializer(), _ascents.value)
    }

    fun removeFromOutbox(req: TickRequest) {
        _outbox.value = _outbox.value.filterNot { it.createdAt == req.createdAt }
        save(outboxFile, TickRequest.serializer(), _outbox.value)
    }

    fun clearLocal() {
        _ascents.value = emptyList()
        _outbox.value = emptyList()
        logbookFile.delete()
        outboxFile.delete()
        refreshedAt.value = null
    }

    /** Creates the ascent, or updates [TickRequest.ascentId] when the request is an edit, and mirrors the result locally. */
    private suspend fun send(req: TickRequest): String {
        val editOf = req.ascentId
        if (editOf != null) {
            api.updateAscent(updateBody(editOf, req))
            val proposed = req.proposedGrade?.trim()?.ifBlank { null }
            _ascents.value = _ascents.value.map { old ->
                if (old.id != editOf) old else old.copy(
                    tick = req.tick, tickName = TickTypes.name(req.tick), gearStyle = req.gearStyle, date = req.date,
                    comment = req.comment.trim().ifBlank { null }, attempts = req.attempts, partners = req.partners.trim().ifBlank { null },
                    suggestedGrade = proposed, proposedGrade = null, grade = req.grade ?: old.grade, gradeBand = if (req.grade != null) req.gradeBand else old.gradeBand,
                    gradeScore = req.gradeScore ?: old.gradeScore,
                    pitches = pitchTicks(req, old), routePitches = req.routePitches ?: old.routePitches, quality = req.quality,
                )
            }
            save(logbookFile, Ascent.serializer(), _ascents.value)
            return "Ascent updated."
        }
        val res = api.createAscent(body(req))
        val id = res.obj("ok")?.long("ascentID") ?: res.obj("data")?.long("id") ?: res.obj("data")?.long("ascentID") ?: clock()
        // An echoed `data` may spell the pitches in a way the parser does not read; what was sent is what the ascent has.
        // It has no route in it either, so the route's grade comes from the request.
        val ascent = res.obj("data")?.let(AscentParser::parse)?.let {
            it.copy(
                id = id, grade = req.grade, gradeBand = req.gradeBand, gradeScore = req.gradeScore,
                suggestedGrade = req.proposedGrade?.trim()?.ifBlank { null }, proposedGrade = null, pitches = it.pitches.ifEmpty { pitchTicks(req, null) }, routePitches = req.routePitches ?: it.routePitches,
                quality = it.quality ?: req.quality,
            )
        } ?: Ascent(
            id = id, routeId = req.routeId, routeName = req.routeName, grade = req.grade, gradeBand = req.gradeBand,
            tick = req.tick, tickName = TickTypes.name(req.tick), gearStyle = req.gearStyle, date = req.date,
            comment = req.comment.ifBlank { null }, cragName = req.cragName, attempts = req.attempts, partners = req.partners.ifBlank { null },
            pitches = pitchTicks(req, null), routePitches = req.routePitches, quality = req.quality,
            suggestedGrade = req.proposedGrade?.trim()?.ifBlank { null }, gradeScore = req.gradeScore,
        )
        _ascents.value = listOf(ascent) + _ascents.value.filterNot { it.id == ascent.id }
        save(logbookFile, Ascent.serializer(), _ascents.value)
        return "Logged as ascent $id"
    }

    private suspend fun body(req: TickRequest): JsonObject {
        val account = auth.account ?: throw IllegalStateException("Not logged in")
        val feedback = feedback(req, null)
        return buildJsonObject {
            put("data", buildJsonObject {
                put("account", account.id)
                put("node", req.routeId)
                put("version", 2)
                putTickFields(req)
                if (req.comment.isNotBlank()) put("comment", req.comment)
                if (req.partners.isNotBlank()) put("with", req.partners.trim())
                req.attempts?.let { put("numberAttempts", it) }
                if (req.pitches.isNotEmpty()) putPitches(req, null)
                req.quality?.let { put("quality", it) }
                feedback?.let { put("difficultyFeedback", it) }
            })
        }
    }

    /**
     * Edits ascent [id]: the whole form goes to `/api/ascent/update`, so an empty comment,
     * attempts or grade clears the stored one (`null` for comment and grade, `""` for attempts:
     * measured 2026-11-15). A network failure parks the edit in the outbox for [retryOutbox],
     * replacing any earlier pending edit of the same ascent; the local copy changes once it is sent.
     */
    suspend fun update(id: Long, req: TickRequest): String {
        val edit = req.copy(ascentId = id)
        return try {
            send(edit)
        } catch (e: IOException) {
            _outbox.value = _outbox.value.filterNot { it.createdAt == edit.createdAt || it.ascentId == id } + edit
            save(outboxFile, TickRequest.serializer(), _outbox.value)
            throw e
        }
    }

    /**
     * Replaces the outbox entry created at [createdAt] with the edited form [req]; nothing is sent.
     * The entry keeps its place, its creation time and, for a pending edit, the ascent it edits.
     */
    fun editPending(createdAt: Long, req: TickRequest) {
        _outbox.value = _outbox.value.map { if (it.createdAt == createdAt) req.copy(createdAt = createdAt, ascentId = it.ascentId, error = null) else it }
        save(outboxFile, TickRequest.serializer(), _outbox.value)
    }

    private suspend fun updateBody(id: Long, req: TickRequest): JsonObject {
        val old = _ascents.value.firstOrNull { it.id == id }
        // Only when the suggestion changed, so that feedback the app did not read (or read wrongly) is never overwritten.
        val suggestion = req.proposedGrade?.trim()?.ifBlank { null }
        val feedback = if (suggestion != old?.suggestedGrade) feedback(req, old?.difficulty) ?: clearedFeedback(old) else null
        return buildJsonObject {
            put("data", buildJsonObject {
                put("ascent", id)
                putTickFields(req)
                put("comment", req.comment.trim().ifBlank { null })
                put("with", req.partners.trim().ifBlank { null })
                if (req.attempts != null) put("numberAttempts", req.attempts) else put("numberAttempts", "")
                // Only when the choice of pitches changed: an untouched ascent keeps whatever pitch
                // details (grades, leaders, comments) it has on theCrag, which the app does not hold.
                if ((old?.pitchNumbers?.sorted() ?: emptyList()) != pitchNumbers(req)) putPitches(req, old)
                // Likewise only when changed: how the listing spells the rating is unverified, so an ascent whose
                // rating the app failed to read must not lose it to an edit of something else. `null` clears (inferred).
                if (old?.quality != req.quality) put("quality", req.quality)
                feedback?.let { put("difficultyFeedback", it) }
                // An override on this ascent is a suggestion the app wrote to the wrong place before 2026-12 (the form showed
                // it as the suggestion, and it goes out as one above): empty strings remove it, as the website's form sends them.
                if (old?.proposedGrade != null) listOf("gradeSystem", "grade", "altGradeSystem", "altGrade").forEach { put(it, "") }
            })
        }
    }

    private fun pitchNumbers(req: TickRequest): List<Int> = req.pitches.filter { it > 0 }.distinct().sorted()

    /** The pitches of [req] as the local copy keeps them; a pitch [old] already had keeps its recorded tick and leader. */
    private fun pitchTicks(req: TickRequest, old: Ascent?): List<PitchTick> =
        pitchNumbers(req).map { n -> old?.pitches?.firstOrNull { it.number == n } ?: PitchTick(n) }

    /**
     * `pitch`: one object per pitch climbed, as the create documentation describes it. Only the
     * mandatory `number` is sent for a new pitch (per-pitch tick, gear style, grade and `leadby` are
     * optional, and their accepted values are not verified); a pitch the ascent already had goes back
     * with the tick theCrag reported for it. An empty array asks for the pitch details to be dropped
     * (whole route again): inferred, like the rest of the update semantics for `pitch`.
     */
    private fun JsonObjectBuilder.putPitches(req: TickRequest, old: Ascent?) {
        put("pitch", buildJsonArray {
            pitchTicks(req, old).forEach { p ->
                add(buildJsonObject {
                    put("number", p.number)
                    p.tick?.let { put("tick", it) }
                })
            }
        })
    }

    private fun JsonObjectBuilder.putTickFields(req: TickRequest) {
        put("climbedGearStyle", TickTypes.apiGearStyle(req.gearStyle))
        put("tick", req.tick)
        put("date", req.date)
    }

    /**
     * `difficultyFeedback` for the grade [req] suggests, as the website's tick form sends it (seen 2026-12-09):
     * one object per part of the grade, `{gradeSystem, grade, difficulty, suggestedGrade}`, where `grade` is the
     * route's grade in that system and `suggestedGrade` the climber's. Both texts go through theCrag's parser to
     * get their systems. [difficulty] is the ascent's stored `soft` … `sand`, sent back so it is not lost.
     * Null when nothing is suggested. A suggestion in another system than the route's is refused: theCrag
     * would have nothing to compare it with.
     */
    private suspend fun feedback(req: TickRequest, difficulty: String?): JsonArray? {
        val text = req.proposedGrade?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val suggested = resolveGrade(text, req.gradeContext, req.gradeStyle)
        val route = req.grade?.trim()?.takeIf { it.isNotEmpty() }?.let {
            try { resolveGrade(it, req.gradeContext, req.gradeStyle) } catch (e: GradeNotRecognised) { emptyList() }
        }.orEmpty().toMap()
        val parts = if (route.isEmpty()) suggested else suggested.filter { it.first in route }
        if (parts.isEmpty()) throw GradeSystemMismatch(text, req.grade, route.keys)
        return buildJsonArray {
            parts.forEach { (system, grade) ->
                add(buildJsonObject {
                    put("gradeSystem", system)
                    route[system]?.let { put("grade", it) }
                    difficulty?.let { put("difficulty", it) }
                    put("suggestedGrade", grade)
                })
            }
        }
    }

    /** What an edit sends to take a suggestion back: the feedback without it, keeping a stored difficulty (inferred; the website was not seen doing this). */
    private fun clearedFeedback(old: Ascent?): JsonArray = buildJsonArray {
        old?.difficulty?.let { d -> add(buildJsonObject { put("difficulty", d); put("suggestedGrade", "") }) }
    }

    /**
     * Asks theCrag's grade parser what [text] means in the route's grade [context]
     * (`AU`, `FR`, …) and [style] (`Free`, `Boulder`). It answers one component per
     * part of the grade (`E1 5b` is two) with the system each belongs to; create
     * wants the pair `gradeSystem`/`grade` and takes a second part as
     * `altGradeSystem`/`altGrade`. Returns (system, grade) pairs in sequence order.
     */
    private suspend fun resolveGrade(text: String, context: String?, style: String?): List<Pair<String, String>> {
        val reply = api.parseGrade(buildJsonObject {
            put("data", buildJsonObject {
                put("text", text)
                context?.let { put("context", it) }
                style?.let { put("style", it) }
            })
        })
        val parts = reply.obj("data")?.obj("components")?.values
            ?.mapNotNull { it as? JsonObject }
            ?.sortedBy { it.int("sequence") ?: Int.MAX_VALUE }
            ?.mapNotNull { c -> c.string("systemLabel")?.let { system -> (c.string("grade") ?: c.string("display"))?.let { system to it } } }
            .orEmpty()
        if (parts.isEmpty()) throw GradeNotRecognised(text, context)
        return parts
    }

    /** The proposed grade meant nothing to theCrag's parser; a rejection, not a network failure, so the tick is not parked. */
    class GradeNotRecognised(text: String, context: String?) : IllegalArgumentException(
        "theCrag does not recognise \"$text\" as a grade" + (context?.let { " in the $it grading context" } ?: "") + ".",
    )

    /** The suggested grade is in a grade system the route is not graded in. */
    class GradeSystemMismatch(text: String, routeGrade: String?, systems: Set<String>) : IllegalArgumentException(
        "\"$text\" is not in the grade system of this route (${routeGrade ?: "?"}, ${systems.joinToString("/")}). Suggest a grade in that system.",
    )

    /**
     * validate answers 202 with the data echoed back (no "ok") and, for a field
     * it dislikes, an `error` object such as `{"gradeError":"invalid grade"}`
     * alongside; HTTP 400 rejections never reach here.
     */
    private fun summarize(res: JsonObject): String = when {
        res.containsKey("error") -> "Rejected: " + (res.obj("error")?.entries?.joinToString("; ") { (field, reason) ->
            "${field.removeSuffix("Error")}: ${(reason as? JsonPrimitive)?.content ?: reason}"
        } ?: res.string("error"))
        res.containsKey("ok") || res.containsKey("data") -> "theCrag would accept this tick."
        else -> res.toString().take(300)
    }

    private fun <T> load(file: File, s: KSerializer<T>): List<T> =
        if (!file.exists()) emptyList()
        else runCatching { json.decodeFromString(ListSerializer(s), file.readText()) }.getOrDefault(emptyList())

    private fun <T> save(file: File, s: KSerializer<T>, items: List<T>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(ListSerializer(s), items))
    }

    companion object {
        private const val MAX_PAGES = 40

        /**
         * Routes with at least one clean ascent ([TickTypes.isSend]); what the area screen can hide.
         * A clean ascent of only some pitches does not count: the route stays unclimbed until an
         * ascent covers all of it. [routePitches] gives the pitch count of the routes on screen;
         * without a count (there or on the ascent) a pitch list cannot be judged and the ascent counts.
         */
        fun sentRouteIds(ascents: List<Ascent>, routePitches: Map<Long, Int> = emptyMap()): Set<Long> =
            ascents.asSequence()
                .filter { TickTypes.isSend(it.tick) && !Pitches.isPartial(it.pitchNumbers, routePitches[it.routeId] ?: it.routePitches) }
                .mapNotNull { it.routeId }.toSet()

        /** Oldest first; ascents without a date last; ties broken by id so the order is stable. */
        val CHRONOLOGICAL: Comparator<Ascent> = compareBy<Ascent>({ it.date == null }, { it.date ?: "" }, { it.id })

        /** The ascents of each route in [CHRONOLOGICAL] order; ascents without a route id are left out. */
        fun ascentsByRoute(ascents: List<Ascent>): Map<Long, List<Ascent>> =
            ascents.filter { it.routeId != null }.sortedWith(CHRONOLOGICAL).groupBy { it.routeId!! }

        /**
         * Which ascents a route row shows as badges: all of them up to three, otherwise the
         * first two in [CHRONOLOGICAL] order. The flag says whether any were left out, so the
         * row can add a truncation mark and never shows more than three badges.
         */
        fun badgeAscents(ascents: List<Ascent>): Pair<List<Ascent>, Boolean> {
            val sorted = ascents.sortedWith(CHRONOLOGICAL)
            return if (sorted.size <= 3) sorted to false else sorted.take(2) to true
        }
    }
}
