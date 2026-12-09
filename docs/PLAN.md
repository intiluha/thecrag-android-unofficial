# theCrag Android client: plan

Status (2026-11-09): Stages 1–3 implemented. Since 2026-11 theCrag answers the node endpoints only
for logged-in sessions, so browsing shares the login cookie jar and the app needs an account for
anything beyond search and the map overview (see `research/api.md` §2). Stage 1 (browse, routes,
search, topos, map) and Stage 2 (login, logbook, ticks) run on a phone; Stage 3 (starred areas kept
offline) is unit-tested end to end against a mock server and awaits its first device run. Research
is in `research/api.md`; sample payloads in `api-samples/`.

## 1. Decisions (settled 2026-10-20)

| # | Question | Decision |
|---|---|---|
| 1 | App licence | Beerware (rev. 42), see `LICENSE`. Data stays CC BY-NC-SA and is not bundled |
| 2 | Name / package id | `thecrag-android-unofficial`; applicationId `xyz.intiluha.thecrag`; launcher label "theCrag unofficial" |
| 3 | Contact theCrag? | No release planned; possibly a single user. Not contacting for now. Keep traffic polite (rate limiter, caches) so this stays a non-issue; revisit if it is ever published |
| 4 | Map tiles | Default: MapLibre Native with OpenFreeMap vector tiles (no key, no registration, OSM data; attribution "© OpenMapTiles © OpenStreetMap contributors"). Options kept open in settings later: OpenTopoMap raster (contours, CC BY-SA, small volunteer servers), OSM raster (meant for osm.org, no prefetch), Thunderforest Outdoors / MapTiler Topo (best hiking maps, need a user-supplied key), Esri World Imagery (satellite, attribution required). Offline tiles for Stage 3: Protomaps PMTiles extracts, which MapLibre can read |
| 5 | minSdk / target | 26 / 35 |
| 6 | DI | Hand-rolled `AppGraph` instead of Hilt: fewer build plugins, single-user app |

## 2. Data strategy (the core constraint)

- **Primary source: the website's own JSON endpoints.** Every API call carries a realistic
  `User-Agent` and `Referer: https://www.thecrag.com/`. Until 2026-11 the anonymous
  `ApacheSessionID` from one `GET /home` was enough (anonweb level); since then the node
  endpoints answer only logged-in sessions, so browsing sends the login cookie (see Stage 2).
- **Topos** come entirely from `show=topo`: image hash, route lines (`objects[].points`)
  and area outlines (`objects[].shape`). Coordinates are in the original image fitted
  into 550x550 (see research). No HTML page loads: those are throttled per IP after a
  few dozen views (302 to a login page), the JSON API is not.
- **Coordinates**: `show=location` for a node, `/api/map/bbox/heirachy` for the map
  viewport, `/api/map/summary/{id}` for all located descendants of an area.
- **Search**: `/api/lookup/node?ancestor=7546063` (global) or scoped to the current area.
- **Politeness**: client-side token bucket (≤1 request/s, burst 3), OkHttp disk cache
  honouring server headers plus a Room cache with a TTL (7 days for nodes, 30 for
  topos/config), ETag reuse. This stays under the partner API's "<10 calls / 10 s"
  guideline per install by a wide margin.
- **Attribution**: every screen with content shows "Data © theCrag contributors,
  CC BY-NC-SA" with a link to the node's page; `beta[]` entries with `publisherID`
  show the publisher name; topos/photos link back to the source.
- **Not used**: `/api/index/*` and `/api/facet/*` (need a key), tab pages (throttled),
  CSV export.

## 3. Architecture

Single-module to start, split into Gradle modules when Stage 3 lands. Dependencies are wired by hand in `AppGraph` (no DI framework).

```
app/
  data/
    remote/     OkHttp + Retrofit, kotlinx.serialization (lenient Long ids), interceptors:
                UA + Referer + cookie jar, rate limiter, session bootstrap/retry
    repo/       NodeRepository, TopoRepository + TopoMapper, MapRepository, RecentStore
    offline/    OfflineStore (pinned responses by URL), OfflineInterceptor, FavouriteDownloader, WorkManager job
  domain/       Node (Area|Route), Grade (context + systems), Topo, TopoPath, GeoBox
  ui/           Jetpack Compose + Material 3, single-activity, type-safe navigation
    browse/     area screen: header, breadcrumb, sub-areas, routes table (grade band colour, stars, style, height, bolts)
    route/      route screen: grade in context, description/access/ethic, FA, topos with this route highlighted
    topo/       zoomable image (Coil) with Canvas overlay: smoothed polylines, icons per point type, labels; tap to select route
    map/        MapLibre: area polygons/markers from bbox hierarchy, tap -> area
    search/     global + scoped lookup
```

Libraries: Kotlin 2.x, Compose BOM, Material 3, Navigation Compose, Retrofit 2 +
OkHttp 4, kotlinx.serialization, Room 2.7, Coil 3, MapLibre Native Android
11.x, kotlinx.coroutines. Tests: JUnit 5 + kotlinx-serialization fixtures from
`docs/api-samples/`, MockWebServer for the session/retry logic.

## 4. Stages and milestones

### Stage 1: anonymous online guide
1. **M1 project skeleton**: Gradle + version catalog, nix build in the container, CI
   workflow (assembleDebug + unit tests), app icon, licence headers.
2. **M2 API client**: session bootstrap, interceptors, models for node/children/
   lookup/location/topo, lenient id parsing, fixtures-based tests.
3. **M3 browse**: World → regions → crags → routes; breadcrumb; route table; route
   screen with beta sections rendered from markdown; grade context from `country/list`.
4. **M4 topos**: topo overlay from `show=topo` (first cut parsed page HTML, replaced
   2026-10-20 when page loads turned out to be throttled); verify scaling against the
   website on three topos (Arapiles, a Fontainebleau boulder, an alpine multi-pitch).
5. **M5 map**: MapLibre screen, bbox hierarchy loading on viewport change with debounce,
   polygons for leaf crags, markers with route counts, "map" button on an area screen.
6. **M6 search + polish** (done): search scoped to the current area, recent items, offline
   fallback from the OkHttp disk cache (theCrag sends no cache headers, so the app stamps
   a 1 h max-age and serves stale copies when the network fails), About screen with
   attribution and cache clearing, minified release build signed with the debug key.
   Skipped: F-Droid metadata (`fastlane/`), since no release is planned.

### Stage 2: account, logbook, ticks (verified live 2026-10-20 with a throwaway account on the test area)
- Login is driven natively: GET the cids.cgi form (session cookie + CSRF), POST the
  credentials, 302 = success, then one `GET /api/account/id/me?cookieAuth=1` for the id.
  No WebView, the login target page is never loaded, the password is never stored.
- The login client (no redirects, no cache) shares one cookie jar with the browse client:
  since 2026-11 theCrag answers the guide only to logged-in sessions, so browsing has to
  carry the login cookie too. Until then browsing stayed anonymous on purpose. A permission
  error while logged in marks the session expired; the Account page verifies the session
  when opened and offers the login form again. Every `/api/` call carries `cookieAuth=1`
  (2026-11-12): without it the guide endpoints accept the cookie only for a short while
  after a page view, which a browser renews on every page and the app never does.
- A tick may carry `numberAttempts` and a suggested grade. The grade is typed as on the
  website; theCrag's own parser (`POST /api/grade`) reads it, and the route's grade, in the route's
  grade context and style, and the call sends them as `difficultyFeedback` (the climber's opinion of
  the grade, not the ascent's `gradeSystem`/`grade` override), so the app never needs a grade-system table. An ascent can be edited (long press in the Logbook or on the
  route page): the same sheet opens filled in and `POST /api/ascent/update` with `{"ascent":id}`
  changes the fields sent; empty fields clear the stored ones. A tick still in the outbox is edited
  in place (nothing sent); an edit made offline is parked in the outbox as well, tagged with the
  ascent id, and goes out as an update on retry. "Climbed with" (2026-11-20) is free text sent as
  `with`, comma separated, members as `@login`; the field suggests the accounts you follow and past
  partners from `/api/lookup/climber` (`mode=follow`, `history`). An earlier probe had read ascents
  back through `/api/ascent/id/N`, which omits `with`, and wrongly concluded the JSON create API
  drops partners; it does not.
- Everything needed is at the `authweb` access level (session cookie + `cookieAuth=1`),
  and the live replies are saved as `api-samples/account_me*.json` and `ascent_*_reply.json`;
  the ascent parser still reads fields defensively with fallbacks.
- Logbook: `GET /api/climber/id/me/ascents?cookieAuth=1&page=N&page-size=250` on request
  only, stored as JSON in private storage. Ticks: `POST /api/ascent/create?cookieAuth=1`
  with the documented v2 schema; `/create/validate` as a dry run; network failures park
  the tick in an outbox with manual retry.
- Delete: `POST /api/ascent/delete?cookieAuth=1` with `{"data":{"ascent":id}}` (long-press in the logbook).
- Export (2026-10-25): the Logbook screen writes the local copy as RFC 4180 CSV through a
  save dialog (`ACTION_CREATE_DOCUMENT`, no storage permission, no network). The
  website also offers `/climber/<slug>/logbook?format=csv` to logged-in users who have
  accepted the terms, and supporters get a personal read key (`/api/logbook/ascents`).
  Paging of the ascents list stops at a short page or when a page adds no new id.
- Unclimbed view (2026-10-26): once a logbook is loaded, the Routes header of an area offers two
  views of the list, All and Unclimbed; the latter drops routes with a clean ascent (onsight, flash,
  redpoint and variants, clean, send, repeat, plain tick; not hang dog, working, attempt, retreat,
  dab). A view, not a setting: nothing is persisted. See `TickTypes.SENDS`.
- Gear style values (2026-11-26): `climbedGearStyle` takes theCrag's gear style stubs, so top rope is
  `top-rope` and via ferrata `via-ferrata`; the app sent `toprope`/`ferrata` and every such tick came
  back HTTP 400. `TickTypes.apiGearStyle` maps the old spellings when sending. See research/api.md §5.
- Multi-pitch (2026-11-27, **not yet tried against the live site**: no account in the dev VM): on a
  route with more than one pitch the tick sheet asks "Pitches climbed", Whole route (default) or any
  set of pitch numbers. Whole route sends nothing extra; a set goes out as `pitch:[{"number":N},…]`,
  the documented create field, with only the mandatory `number`. An edit sends `pitch` only when the
  set changed (`[]` to go back to the whole route), so pitch details entered on the website survive
  an edit of anything else. Ascents read from theCrag keep their pitch list (`AscentParser` tries the
  documented spellings); the route page says "whole route", "pitch 1 of 3" or "all 3 pitches" per
  ascent, the Logbook "pitch 1" (plus "of N" when the count is known), the CSV has a `pitches`
  column. Unclimbed view: a clean ascent of only some pitches does not make the route climbed; an
  ascent without pitch details, or listing every pitch, does (`Pitches`, `sentRouteIds`). The route
  JSON gives only the pitch count, no per-pitch grades or heights, so the sheet offers numbers only.
- Open: the multi-pitch items of `research/api.md` §5 (reply shape of `pitch`, whether update
  replaces the list, per-pitch `tick`/`leadby` values); whether the `climbedGearStyle` values
  `second` and `solo` (not route styles, so no stub to copy) are right, paging of the ascents
  list beyond one page (no `query.page` seen in the reply), the
  partner-key OAuth path if theCrag ever grants one.

### Stage 3: offline favourites (implemented 2026-10-25)
- No Room after all. The pinned store (`data/offline/OfflineStore`) keeps whole HTTP
  responses keyed by request URL under `filesDir/offline/` (`index.json`, one manifest
  per favourite, `blobs/sha1(url)`), and `OfflineInterceptor` answers those URLs before
  the OkHttp cache. Nothing in the repositories or UI knows about offline: they issue
  the same requests as always. `OfflineKeysTest` pins the hand-built URLs to what
  Retrofit sends.
- Starring an area (star in the top bar; World cannot be starred; areas above 3000
  routes are refused) walks the subtree: the area and every sub-area (detail + topos),
  their `children/area` and `children/route` listings, every route (detail + topos)
  and every topo image at width 1200. Nodes come in batches of 50 from
  `/api/node/ids?id=…&show=ancestors,info,location,topo` (verified live with 105 ids,
  600 kB) and are split into `{"data": node}` bodies stored under both the detail and
  the `show=topo` key. A 300-route crag is about a dozen JSON calls plus one per image
  (~400 kB each); all through the normal client and its rate limiter.
- Runs as a foreground WorkManager job with a progress notification (`dataSync`
  foreground service type, POST_NOTIFICATIONS asked for on first star). Plain network
  failures retry with backoff; the Offline screen shows status, size, Update (full
  re-download) and Remove. A download resumes where it stopped.
- Refresh on a starred area fetches live and replaces the pinned copy. Clearing the
  cache leaves starred areas alone; removing a favourite deletes blobs no other
  favourite references.
- Not done: offline map tiles (the map stays online; PMTiles extracts remain the
  option), offline search (lookup is live only), a size cap across favourites.

## 5. Risks

| Risk | Mitigation |
|---|---|
| theCrag objects or blocks the UA/Referer trick | Keep the data layer behind one interface; obey any request to stop; ask early |
| Gating details change (Referer, cookie, levels) | Detect `insufficient-api-permissions`, re-bootstrap session, surface a clear error; endpoints covered by fixture tests |
| Cloudflare bot rules on image/API hosts | Realistic UA; no bursts; exponential backoff on 403/429 |
| Topo coordinate space wrong | M4 includes side-by-side verification before building on it |
| Publisher-copyrighted descriptions | Show attribution, allow hiding publisher content in settings |
| Ids > 2^31 and mixed string/number | Lenient `Long` serializer, tested with `9091907751` |

## 6. Build environment

`shell.nix` (nixpkgs nixos-26.05, platform 35 + build-tools 35.0.0, no NDK, emulator or
system images; JDK 17, Gradle, adb, gh, just) is the whole toolchain; there is no Gradle
wrapper. Recipes in the `Justfile` run inside `nix-shell` (`just check`, `just run`,
`just release`, `just publish <tag>`), the same layout as the owner's other Android apps.
Release signing: committed `release.p12`, password prompted by `just release`, read by
Gradle only for release tasks. Debug signing: committed `debug.p12` with the conventional
`android` password, so dev builds from any machine update each other. In the Claude container the shell must be started as
`env -u LD_LIBRARY_PATH nix-shell --run '…'`. No emulator anywhere: UI verification
happens on the owner's device.
