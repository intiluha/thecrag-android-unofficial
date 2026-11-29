package xyz.intiluha.thecrag.data.auth

import kotlinx.serialization.json.JsonObject
import okhttp3.ResponseBody
import xyz.intiluha.thecrag.data.remote.THECRAG_BASE
import xyz.intiluha.thecrag.data.remote.dto.DataObj
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.FieldMap
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

/** Where the website sends the browser after login; we never follow it. */
const val LOGIN_TARGET = THECRAG_BASE + "home"

/**
 * Calls that carry the logged-in session cookie. They go through a client of
 * their own (separate cookie jar, no redirects, no cache) so the account is
 * disclosed only for login, identity, the own logbook and ticks. Everything is
 * `authweb` level: the session cookie plus `cookieAuth=1`, as the website's
 * own JavaScript does.
 */
interface AuthApi {
    /** The login form; its HTML carries the per-session CSRF token and sets the session cookie. */
    @GET("CIDS/cgi-bin/cids.cgi?C:HideNavigation=1&C:State=13216")
    suspend fun loginForm(@Query("D:LoginTarget") target: String = LOGIN_TARGET): Response<ResponseBody>

    /** 302 to the target on success; 200 with the form and an alert on failure. */
    @FormUrlEncoded
    @POST("CIDS/cgi-bin/cids.cgi")
    suspend fun login(@FieldMap fields: Map<String, String>): Response<ResponseBody>

    @GET("api/account/id/me?cookieAuth=1")
    suspend fun me(): DataObj<JsonObject>

    @GET("api/climber/id/me/ascents?cookieAuth=1")
    suspend fun ascents(@Query("page") page: Int, @Query("page-size") pageSize: Int): JsonObject

    @POST("api/ascent/create?cookieAuth=1")
    suspend fun createAscent(@Body body: JsonObject): JsonObject

    /** `{"data":{"ascent":id}}` -> 202 `{"ok":{}}`. */
    @POST("api/ascent/delete?cookieAuth=1")
    suspend fun deleteAscent(@Body body: JsonObject): JsonObject

    /**
     * Edits an ascent: `{"data":{"ascent":id, …}}` with any subset of the create fields; only the
     * fields sent change. `null` clears a grade or comment, `""` clears `numberAttempts`. Answers
     * 202 with the data echoed, 400 with an `error` object for a bad field (verified 2026-11-15).
     */
    @POST("api/ascent/update?cookieAuth=1")
    suspend fun updateAscent(@Body body: JsonObject): JsonObject

    /**
     * The website's climber completion: `mode=follow` lists the accounts you follow, `history` your past
     * partners (both work with an empty search and filter by login or name prefix), `all` every member.
     */
    @GET("api/lookup/climber?cookieAuth=1")
    suspend fun lookupClimber(@Query("search") search: String, @Query("mode") mode: String, @Query("page-size") pageSize: Int = 100): JsonObject

    /** Same checks as create without writing anything: the "dry run". Answers 202 with the data echoed. */
    @POST("api/ascent/create/validate?cookieAuth=1")
    suspend fun validateAscent(@Body body: JsonObject): JsonObject

    /**
     * theCrag's grade parser, used by the website's grade inputs. `{"data":{"text","context","style"}}`
     * answers `data{components{<part>{systemLabel, grade, sequence}}, grade, gradeInContext, systemText}`;
     * an unknown grade has empty `components`. Needs the logged-in session.
     */
    @POST("api/grade?cookieAuth=1")
    suspend fun parseGrade(@Body body: JsonObject): JsonObject

    /**
     * Updates a route: `{"data":{"node":id, "submittor":accountId, …}}` with the fields to change, of which
     * the app sends only `bolts` and `heightText` (API article, "Update Route"). Needs edit rights on the crag.
     */
    @POST("api/route/update?cookieAuth=1")
    suspend fun updateRoute(@Body body: JsonObject): JsonObject

    /** Checks a route update without writing it; used to learn whether the account may edit the route. */
    @POST("api/route/update/validate?cookieAuth=1")
    suspend fun validateRouteUpdate(@Body body: JsonObject): JsonObject
}
