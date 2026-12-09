# theCrag data access: research notes (2026-10-20)

Everything below was verified with `curl` from the dev container on 2026-10-20 unless
marked **inferred**. Trimmed sample responses are in `../api-samples/`.
The site is behind Cloudflare and is sensitive to the `User-Agent`: curl's default
UA and the bare string `Mozilla/5.0` get HTTP 403; a full desktop-browser UA and
`okhttp/4.12.0` both work. The app must send a stable, realistic UA.

## 1. Two APIs, one URL space

| | Official partner API | What the web UI uses |
|---|---|---|
| Docs | <https://www.thecrag.com/en/article/api>, WADL at `/api-wadl.xml` (140 resources) | undocumented, same `/api/...` paths |
| Auth | app key (`?key=` or `X-CData-Key: key=…;`), OAuth **1.0a** HMAC-SHA1 for user data | anonymous web session (see §2) |
| Availability | "THE API IS CURRENTLY CLOSED FOR NON-COMMERCIAL APPLICATIONS"; key only after a signed agreement; sandpit.thecrag.com is down (522) | works today, no key |
| Terms | <10 calls / 10 s across all installs; no caching/storing unless negotiated; attribute contributors; check publisher `copyrightID` on descriptions/photos/topos; data is CC BY-NC-SA | site terms forbid screen scraping and say programmatic access must go via the API; the API article says the site's own secondary endpoints are "not for client apps without special permission" |

Self-serve official path that exists today: **personal API keys** (supporters only,
Settings > API Keys) giving read-only access to the user's *own* logbook:
`GET /api/logbook/ascents?page=N&since=<epoch>` with `X-CData-Key: key=<key>`,
250 per page, hidden weekly token budget. Docs: `/en/article/logbookreadapi`.

## 2. Access levels (the key finding)

Error bodies name the level an endpoint needs. What grants each level, verified:

| Level | Granted by | Unlocks |
|---|---|---|
| none | browser-like UA only | `/api/lookup/*`, `/api/config/*` |
| `thecragreferrer` | header `Referer: https://www.thecrag.com/<anything>` | `/api/map/*` |
| `anonweb` | Referer **and** the anonymous session cookie `ApacheSessionID` (set by a plain `GET /home`; `userstatus=anon`, `acceptedterms=0` come with it; ~2 year expiry) | **Until 2026-11:** `/api/node/id/*`, `/api/node/ids`, `/children/*`, `/api/country/list`, `/api/map/summary/*`, every `show=` option tried. **Since 2026-11-09 (checked):** none of these; they answer `insufficient-api-permissions` (HTTP 400) for anonymous sessions. `/api/lookup/*` and `/api/map/bbox/*` still work. |
| `authweb` | Referer **and** the `ApacheSessionID` of a logged-in session (website login form); without `cookieAuth=1` the guide endpoints accept the cookie only for a short while after a page view (measured 2026-11-12: 200 right after login, 400 `insufficient-api-permissions` 30 min later with no page loaded in between, 200 again right after a `GET /home` or a crag page with the cookie); with `cookieAuth=1` they accept it regardless, like the account endpoints, so the app sends it on every `/api/` call (open endpoints and anonymous sessions accept it too) | Everything `anonweb` used to unlock, plus `/api/account/id/me`, `/api/climber/id/me/ascents`, ascent create/delete. Checked 2026-11-09 with the throwaway account on every endpoint the app uses. |
| `node` | not reachable anonymously | `/api/facet/*`, `/api/index/*` (the bulk/offline endpoints) |
| `endpoint` | not reachable anonymously | `/api/area/id/N/topos`, `/photos`, `/beta` |
| key / OAuth | partner key | everything, writes |

Errors are HTTP 400 with `{"error":…,"errorLabel":"insufficient-api-permissions"|"invalid-api-key"|…}`.
**Throttling (observed 2026-10-20):** after a few dozen anonymous HTML node-page loads
from one IP, every node page answers `302` to `swamp.processing.thecrag.com`, which
redirects to `/processmap/login?throttled=1`, which serves the login page with HTTP 200.
It is per IP (a fresh session cookie or no cookie makes no difference) and hits only
HTML; `/api/*` kept answering normally throughout. The "tab" HTML pages
(`/routes`, `/maps`, `/topos`, `/photos`, `?format=csv`) redirect anonymous clients to
a login page; the main node pages do not.

## 3. Read endpoints that work anonymously (anonweb)

Base `https://www.thecrag.com`. All return `{"data": …, "query": {…}}`.

| Endpoint | Notes | Sample |
|---|---|---|
| `GET /api/node/id/{id}` | area or route. `show=` is repeatable: `ancestors` (breadcrumb from World), `children`, `info` (beta sections: Description, Access Issues, Approach, Descent Notes, Ethic; `inheritedFrom` marks text inherited from an ancestor), `location` (`geometry`: `center`, `lat`/`long`, `point`, `bbox`, `boundary` polygon, `altitude`), `topo` (see §4), `tags`, `karma`. `markupType=html` renders markdown to `markupHTML`, default gives `markdown`. Aliases: `/api/area/id/`, `/api/route/id/`, `/api/climb/id/`. | `area_11740915_show_ancestors.json`, `area_11962579_show_location_geometry.json`, `route_12873151_show_all.json` |
| `GET /api/node/ids?id=a,b,c&show=…` | batch form, `data` is an array; `show` comma-separated. Verified 2026-10-25 with 105 ids and `show=topo,info,ancestors`: 600 kB in 0.3 s, ~5.7 kB per route. The offline downloader uses it in batches of 50 | |
| `GET /api/node/id/{id}/children` `/children/area` `/children/route` | sub-areas (with `geometry`) or routes; `flatten=data[id,name,…]` trims fields | `area_11764567_children_area.json`, `area_11962579_children_route.json` |
| `GET /api/country/list` | country → node id + default grade context | `country_list.json` |
| `GET /api/lookup/node?search=&ancestor={id}&page-size=&page=` | search box; `ancestor` is mandatory (World = `7546063`); route `qualifier` is the grade | `lookup_node.json` |
| `GET /api/lookup/crag?search=` | crags only; `&opensearch=1` gives names only | |
| `GET /api/map/summary/{id}` (Referer only) | `[nodeId, lon*1e6, lat*1e6, unlocatedRoutes?, relDepth]` rows for all located descendants | `map_summary_11740915.json` |
| `GET /api/map/bbox/heirachy?s=minLon,minLat,maxLon,maxLat&f=geometry,numberRoutes,numberAscents,gearStyles&v=<fov>` (sic, Referer only) | nested tree of areas intersecting the bbox with `center`, `bbox`, leaf `geometry` (polygon as a JSON string); `&o=id,id` loads deltas | `map_bbox_heirachy.json` |
| `GET /api/map/tile/poipath?lat=&long=` | POIs / approach paths; returned empty at every place tried | |
| `GET /api/config/grade/{system,type,context}`, `/api/config/ascent/{ticktypes,quality,relativedifficulty}`, `/api/config/structured-tags` | static config, no auth | |

Not available anonymously: `/api/index/summary|detail` (bulk sync), `/api/facet/*`
(sorted/filtered lists), `/topos`, `/photos`, `/beta`, route ascents, CSV export.

### Node model
- One numeric id space for areas and routes. Ids exceed 2^31 and sometimes arrive as
  JSON strings (`"id":"12873151"`, `childIDs` mixes both). Parse as `Long` leniently.
- Area fields: `name, asciiName, type:"area", subType (Region|Area|Crag|Cliff|Sector|Boulder…), urlStub, urlAncestorStub, parentID, depth, childIDs, subAreaCount, numberRoutes, numberTopos, numberPhotos, ascentCount, hasTopo, averageHeight [27,"m"], seasonality[12], gbRoutes[6]/gbAscents[6] (per grade band), priceCategory, isTLC/tlc (top level crag), altNames, unique (blurb), siblingLabel (number in the guide)`.
- Route fields: `grade, gradeInContext, context ("AU"), gradeBand (0-5), gradeStyle, rawGrade, gradeAtom, systems{systemId:[grade]}, style (Sport|Trad|Boulder|…), styleStub, flags, stars (0-3), qualityScore, popularity, ascentCount, bolts, height ["18","m"], pitches, siblingLabel, history[{type:"First Ascent", climbers, date}], beta[], topos[]`.
- `beta[]` entries carry `copyrightID`/`publisherID` when the text comes from a third-party publisher (e.g. ACA Route Register) → must be attributed.
- Web page URLs: `/en/climbing/{urlStub}`; nodes without a stub use `/en/climbing/{urlAncestorStub}/{slug}/route/{id}` or `/area/{id}`. The server resolves pages by id regardless of the path, so `/en/climbing/world/area/{id}` and `/en/climbing/world/route/{id}` return the page directly (HTTP 200, no redirect); the app uses these.

## 4. Topos

`show=topo` on an area or route returns `topos[]`:

```
{ id, hashID (40-hex sha1 of the image), node, name, type:"topo",
  width, height            // base coordinate space of the overlay (e.g. 413 x 550)
  origWidth, origHeight    // original image pixels (1200 x 1600)
  rotate, aspectFlipped,   // 270 / 1 when the stored photo is sideways (see image URL below)
  lastUpdated, positionMinLabel, positionMaxLabel, linked,
  insideNode { …full area node… },
  objects[] { objectID, objectType:"Area"|"Route", parentObjectID, shape, siblingLabel, …node fields… } }
```

- **Area outlines** come with `shape`: first token `x y <opts> <urlencoded label>` where
  opts = halign(l/c/r) valign(t/m/b) visibility(v/h) line(n/y/p) expand(d/a); the rest are
  polygon vertices `x y`.
- **Route lines are in the JSON after all**: route objects have `shape: null` but carry
  `points` (`"298 401 label,283 292,…,226 60 lower"`), byte-identical to the `data-topodata`
  the website embeds in its pages. The first research pass only looked at `shape`, and
  M4 scraped `div.phototopo[data-topodata]` from the page HTML until page loads turned
  out to be throttled (above). Samples: `../api-samples/route_12873151_show_topo.json`,
  `../api-samples/area_2306004858_show_topo.json`.
  `points` is a comma list of `x y [type]`; types: `label, endarrow, draw, bolt, piton, thread, lower, anchor, belay, belayfixed, belaynatural, belaysemi, belayhanging, crux, warning, jumpoff`, trailing `hidden`. The site smooths the polyline in SVG (`static.thecrag.com/cids/phototopo-1.1.65.js`, which just applies a server-supplied `viewScale`, "scale of max size of topo").
  **Coordinate space** = the original image fitted into a 550x550 box. Verified on five
  topos: 898x823 -> 550x504 (page `data-width/data-view-scale` = 349/0.6345), 428x700 ->
  336x550, 4624x3468 -> 550x412 (Shengavit, five topos), 7000x5250 -> 550x412 (Ohanavan
  area outlines). The JSON `width`/`height` is unreliable: it is the fitted size for old
  topos and the original size for newer ones; use `origWidth`/`origHeight`.
  The route number drawn on the topo is `siblingLabel`; `gradeBand` is the `gbN` class.
- Image URL: `https://image.thecrag.com/{W}x/{h[0:2]}/{h[2:4]}/{hashID}` scales to the width and
  keeps the aspect (`x{H}/` by height). `{W}x{H}/` **crops to fill** that box, checked
  2026-10-25 on an 8064x4536 topo: 1200x1600 returned its middle 42 percent. Without the size segment it
  returns the original. No auth; needs the realistic UA.
  **Rotated photos** (checked 2026-10-26, Vedi / The Fortress 11404234257): the topo has
  `rotate: 270, aspectFlipped: 1` and `origWidth`/`origHeight` give the *turned* sides
  (3024x4032 for a photo stored as 4032x3024); the overlay coordinates are in that turned
  space. The website asks for `{W}x{H}/filters:rotate(270)/…` (Thumbor syntax). The
  server resizes the stored photo first and rotates second, so `1200x/filters:rotate(270)/`
  comes back 900x1200 and `x1200/filters:rotate(270)/` 1200x1600; the app uses the latter
  form for quarter turns. Sample: `../api-samples/area_11404234257_show_topo.json`.

## 5. Auth, logbook, ticking (Stage 2 inputs)

- Website login: `GET /processmap/login?return=…` → 302 → `/CIDS/cgi-bin/cids.cgi` form.
  `POST /CIDS/cgi-bin/cids.cgi` form-urlencoded with `D:Login, D:Password, State:Login, C:ResetContinueURL=1, D:LoginTarget, C:Portal=Default Licensee, D:CSRF` (CSRF scraped from the GET). Google and Facebook login exist (JS `googleBoot()`, `FBboot()`). No JSON login endpoint.
- The site's JS (`common-1.1.78.js`, `postAPI`) sends JSON writes to `/api/<x>/update?cookieAuth=1`, i.e. the session cookie authenticates `/api` calls when `cookieAuth=1` is present. Whether `POST /api/ascent/create?cookieAuth=1` accepts this is **inferred** (not tested; nothing was posted).
- Official ascent write (OAuth1): `POST /api/ascent/create` (and `/create/validate`) with `{"data":{account, node, version:2, tick, date, climbedGearStyle, grade, gradeSystem, quality, relativeDifficulty, comment, trip, numberAttempts, externalUuid, pitch[]}}` → `{"ok":{"ascentID","uri"}}`. Tick types per gear style are in `/api/config/ascent/ticktypes` (open endpoint). Quality: crap…megaclassic. Relative difficulty: soft…sand.
- Reading ascents (key/OAuth): `/api/climber/id/N/ascents`, `/api/ascent/id/N`, `/api/facet/ascents/at/N/by/A`. Self-serve: personal key `/api/logbook/ascents` (§1).
- **authweb level (verified 2026-10-20 from error messages, no login performed)**: with `cookieAuth=1`,
  `/api/(climber|user|account)/id/(me|N)`, `.../ascents`, `.../target-lists`, `/api/ascent/id/N`,
  `POST /api/ascent/create` and `/create/validate` all require "minimum level authweb", i.e. a
  logged-in session cookie. `/api/logbook/ascents` needs level `logbook` (the personal key).
  The login form `GET /CIDS/cgi-bin/cids.cgi?C:HideNavigation=1&C:State=13216&D:LoginTarget=…`
  is served to a plain client (200, sets `ApacheSessionID`, carries `D:CSRF`). A wrong login
  answers 200 with the form again and `<div class="alert alert-danger">Your username is not
  listed</div>`; success is expected to be a 302 to `D:LoginTarget` (inferred, untested).
- **Verified live (2026-10-20, throwaway account, test area only):** the login POST answers
  `302` to `cids.cgi?C:State=Home&D:LoginTarget=…` and re-sets `ApacheSessionID` (two Set-Cookie
  headers, the second with a 3-year expiry); no email verification is needed for API use.
  `GET /api/account/id/me?cookieAuth=1` -> `data{id, login, name, slug, private, ascentCount,
  country…}` (`api-samples/account_me.json`). `GET /api/climber/id/me/ascents?cookieAuth=1` ->
  `data[]{id, date (ISO datetime), logDate, markdown, climbedGearStyle, tick{label,name},
  route{id, name, gradeBand, stars, style, ancestors[]}, account{…}}`, no paging info in
  `query` (`account_me_ascents.json`). `POST /api/ascent/create/validate?cookieAuth=1` with
  the v2 body answers **202** echoing `data` (no `ok`); `POST /api/ascent/create` answers 202
  with `ok{ascentID, eventStats, isFirstAscent}`; `POST /api/ascent/delete` wants
  `{"data":{"ascent":id}}` (`{"id":…}` -> 400 `ascentError: mandatory field`) and answers
  202 `ok{}`. Rejections are HTTP 400 with `error{field: reason}`.
- **Session lifetime (measured 2026-11-10, throwaway account, curl):** the login cookie
  carries a ~2-year expiry and theCrag honours it. Three sessions probed every 10 min for
  6 h never failed; sessions left completely idle were still accepted after 1, 2, 4, 6, 8
  and 16 h, with and without the `userstatus=user`/`acceptedterms`/`NavCtx` cookies the
  post-login redirect sets in a browser. Several sessions of one account coexist; the
  anonymous helper cookies and a plain `GET /home` do not disturb a logged-in session; API
  responses never set cookies; the login form has no remember-me field. So a session that
  dies on a phone within a day was not expired by the server for idleness.
- **Ascent extras (verified 2026-11-15, test ticks created and deleted in the test area):**
  `numberAttempts` (integer; else `numberAttemptsError: not an integer`) and `gradeSystem` +
  `grade` (system label such as `AU`, `FR`, `YDS`, `BLDV`, `FB`; the pair is checked, `gradeError:
  invalid grade` for `AU`/`7a` or `UK`/`E1 5b`; a compound grade goes as `gradeSystem`/`grade` plus
  `altGradeSystem`/`altGrade`, e.g. `UK`/`E1` + `UKT`/`5b`) are stored and read back as sent
  (`api-samples/ascent_id_reply.json`). `create/validate` answers 202 with the data echoed and, for
  a bad field, an `error` object beside it (`{"gradeError":"invalid grade"}`); it echoes unknown keys
  without complaint, so it cannot tell which keys exist. `POST /api/grade?cookieAuth=1` with
  `{"data":{"text","context","style"}}` is the website's grade parser (`api-samples/grade_parse_reply.json`):
  `components{<part>{systemLabel, grade, sequence, interpretations[]}}` plus top-level `grade`,
  `gradeInContext`, `systemText`; unknown text gives empty `components`; no `context` means `US`;
  `E1 5b` in context `UK` comes back as `UK`/`E1` and `FR`/`5b`. **Partners** go as `with`, one string
  as the website sends it (`"@a_john, Dave Smith"`: members as `@login`, anyone else as free text,
  comma separated), on both `ascent/create` and `ascent/update`; `null` or `""` clears it. The listing
  and `/api/ascent/id/N?full=1` return it as `with`; the plain `/api/ascent/id/N` leaves it out, which
  is why an earlier probe (2026-11-15) wrongly concluded the field was dropped (corrected 2026-11-20).
  `/api/lookup/climber?search=…&mode=follow|history|you|karma|login|all` is the website's climber
  completion (`follow` = accounts you follow, `history` = past partners; items `{id, login, name}`);
  `/api/climber/update` with `{"data":{account, follow:[{account, status}]}}` toggles following.
- **Editing an ascent (verified 2026-11-15, test ascents created, edited and deleted):** `POST
  /api/ascent/update?cookieAuth=1` with `{"data":{"ascent":id, …}}` and any subset of the create
  fields (`tick`, `date`, `climbedGearStyle`, `comment`, `numberAttempts`, `gradeSystem`/`grade`,
  `altGradeSystem`/`altGrade`); only the fields sent change (202, data echoed). `ascent` is the
  mandatory id key (`id` → `ascentError: mandatory field`; an unknown id → `not a valid ascent`).
  Clearing: `null` removes a grade (`gradeAtom` disappears) and the comment, but leaves
  `numberAttempts`; `""` clears `numberAttempts` and the grade and stores an empty comment. A bad
  grade pair answers 400 with `error.gradeError`. Listing items carry `numberAttempts`,
  `gradeSystem`, `grade` and `markdown` only when set, so a top-level `grade` beside `gradeSystem`
  is the climber's own grade and a plain ascent has neither.
- **Gear style values (2026-11-26, not posted: no test account at hand):** top-rope ticks sent as
  `climbedGearStyle: "toprope"` were refused with HTTP 400 whatever the tick. theCrag's gear style
  stubs, as `/api/map/bbox/heirachy?f=gearStyles` lists them, are `alpine, boulder, dws, ice, sport,
  top-rope, trad, via-ferrata`; a route's `styleStub` uses the same set and is what the app has always
  sent for sport, trad and boulder. The app now sends `top-rope` and `via-ferrata`. The ticks the
  create documentation lists for top rope (`onsight, flash, clean, dog, ropedsolo, attempt, tick`) are
  unchanged; `/api/config/ascent/ticktypes` (needs the anonymous session cookie now) names the stored
  forms `topropeonsight, topropeflash, topropeclean, toproperest`, so the listing may return those.
  A field rejection is `{"error": {"<field>Error": "<reason>"}}`: `error` is an object there, not
  the string the permission errors carry.
- **Pitches of an ascent (2026-11-27; documentation only, nothing below was tried live: no account
  was available).** *Documented:* create takes an optional `pitch` array, each entry `{number
  (mandatory), climbedGearStyle, tick, heightText, gradeSystem, grade, altGradeSystem, altGrade,
  leadby, comment}` (API article, "Create Ascent"; the WADL words it as a list of hashes
  `{number, linkup, leadby, gradeSystem, grade, altGradeSystem, altGrade}` and lists the same
  `pitch` parameter for `ascent/update`). On the reading side the personal-key logbook
  (`/en/article/logbookreadapi`) lists `pitch`: "(trad / multi-pitch only) Array of pitch-level tick
  results", without showing an entry; the facet API returns `Pitch` as arrays `[number, leadby,
  rating system, grade, alt rating system, alt grade, linkup]`. The route JSON carries the count
  only (`pitches`, 1 for a single pitch; `height` is one number; nothing per pitch in
  `route_12873151_show_all.json` or the topo samples). The site's `common-1.1.78.js` has no pitch
  code: the website's tick form is rendered by the server. *Inferred, to be checked with a real
  multi-pitch ascent:* that `/api/climber/id/me/ascents` and `/api/ascent/id/N?full=1` return the
  list under `pitch` as objects with `number` (the parser also accepts `pitches`, the facet arrays,
  bare numbers, `tick` as label or `{label, name}`, `leadby` as text or an account object); that an
  ascent with no `pitch` is the whole route and one with `pitch:[{number:1}]` is shown by theCrag as
  the first pitch only; that a pitch with only `number` is accepted (no per-pitch `tick` is sent);
  that `ascent/update` replaces the whole list with the one sent and `pitch: []` clears it; whether
  the ascent's route stub ever carries `pitches` (the single-pitch samples do not, so the app
  remembers the count from the tick sheet). The values `leadby` takes are unknown, so the app
  shows it when present and never sends it. The "trad" in the logbook article suggests single-pitch
  trad ascents may come with a one-entry `pitch`; the app treats that as the whole route.
- **Quality of an ascent, the climber's stars (2026-11-28; documentation only, not tried live: no
  account was available).** *Documented:* create and update take an optional `quality`, "one of
  (crap | poor | average | good | excellent | classic | megaclassic)" (WADL and the API article,
  whose example posts `"quality": "classic"`). The help article "Stars and route quality" gives the
  website's names and the stars each counts as: Mega Classic and Classic three, Very Good
  (`excellent`) two, Good one, Average, Don't Bother (`poor`) and Crap none; a route's `stars` come
  from the average of these. `/api/config/ascent/quality` would list them but answers 400
  `insufficient-api-permissions` to an anonymous session. *Inferred:* that the listing and
  `/api/ascent/id/N` return the rating under `quality` as that label (the parser also takes the
  website's name or a `{label, name}` object, as `tick` comes); that `quality: null` on update
  clears it. Because the read side is unverified, an edit sends `quality` only when the rating
  was changed in the form, so a rating the app failed to read is never wiped.
- **Route update, for the bolts/length prompt (2026-11-28; the write itself is from documentation,
  not tried live).** *Documented:* `POST /api/route/update` with `{"data":{"node":id,
  "submittor":accountId, …}}` and any of the route fields; the app sends only `bolts` ("cannot be
  zero") and `heightText` (metres by default, `100ft` for feet, commas between pitches).
  `/api/route/update/validate` checks an update without writing it (WADL).
- **Grades of a logbook entry (2026-12-02; read off the samples, the graded case not seen live).**
  An ascent the climber graded carries their grade at the top level: `grade`, `gradeSystem`,
  `gradeAtom{grade, gradeBand, internal:[272,286]}`, `gradeBand` and `gradeScore` are all of that
  grade, not of the route (`ascent_id_reply.json`: top-level band 3 beside a route of band 0). The
  route's own grade is in the `route` stub. The only stubs sampled are of an ungraded route and hold
  `gradeBand: 0` and `gradeAtom{gradeBand: 0, type: "grade"}`, no `grade` key. *Inferred:* a graded
  route's stub has the `gradeAtom` a route listing gives (`context, grade, gradeInContext, gradeBand,
  internal:[lo,hi]`), maybe `grade` beside it. `internal` (`rawGrade` in a route listing) is the
  grade's range on one scale shared by all grade systems (FR 7a 272 to 286, AU 23 scores 276, AU 27
  326 to 338), which is what the logbook's "this grade and harder" filter compares. The app shows the
  route's grade and band, reads the score from `gradeAtom.internal`, and keeps the climber's grade
  apart (`my grade 7a` in the row).
- **Grade systems and conversion (2026-12-09, fetched with an anonymous session cookie).**
  `/api/config/grade/system` lists every grade system: `label` (`FR`, `AU`, `YDS`, `BLDV`, `FB`…), `name`,
  `abbreviatedName`, `type` (`Free`, `Boulder`, `Aid`…), `scoreable`, and `grade[]` with `label`, `bandLevel` and
  `score: [middle, low, high]` on the internal scale (FR `7a` `[279,272,286]`, AU `23` `[276,268,283]`). Within a
  system the ranges follow one another without a gap, so this is the conversion table between systems: a route's
  `rawGrade` middle falls into exactly one grade of each. Free systems end at 500, boulder ones go to 550, and
  the two kinds share the scale (FB `7A` is 326 to 338, the same as FR `7c`). An open-ended top grade has
  `-1` for middle and high (UK `E11`); a grade without `score` cannot be placed (`--`, FR `9c+`).
  `/api/config/grade/context` gives, per country context, the systems tried when parsing and their display
  order. The app keeps a copy of the free and boulder systems worth choosing between
  (`domain/GradeTables.kt`) and sets its grade filters in the one chosen on the Account page.
- **Grade suggestion against grade override (2026-12-09; from one update the website's tick form sent,
  pasted by the owner; nothing was posted from here).** The ascent's `gradeSystem` + `grade` are an
  *override*: they say the ascent was of something graded differently from the route (a variant), and
  the website's form sends them as empty strings when unused. A climber's opinion of the route's
  grade goes in `difficultyFeedback`, an array of `{gradeSystem, grade, difficulty, suggestedGrade}`:
  `grade` is the route's grade in that system (`FR`/`7b+`), `suggestedGrade` the climber's (`7b`),
  `difficulty` how it felt for the grade (`soft`; presumably the `soft | easy | average | hard | sand`
  the documentation lists for `relativeDifficulty`). The API article only says `difficultyFeedback :
  optional`. The app wrote suggestions as overrides until this was seen. *Inferred:* that create takes
  the same array; one entry per grade system for a compound grade; that entries may leave out
  `difficulty`, or `grade` on an ungraded route; that the listing returns the array as written; that
  an entry with an empty `suggestedGrade`, or an empty array, takes a suggestion back.
- **Edit rights (checked live 2026-11-29 from a logged-in browser session).** They are per crag
  (karma against a threshold that rises with the crag's level, or a granted Editor role; help
  article "User permissions"), and no read states them: `show=karma` on a node adds nothing,
  `/api/node/id/N/karma` is closed to web sessions ("insufficient access"), and the account JSON has
  only `totalKarma`. The website knows because its pages are rendered on the server. What does
  answer is `POST /api/route/update/validate?cookieAuth=1` with only `node` and `submittor`:
  `202 {"data":{…}}` for a route the account may edit, `400 {"data":{…},"error":{"canError":"must
  be an editor or have medium karma for this crag"}}` for one it may not. The app asks that way
  and takes anything but acceptance as "do not ask".
- OAuth 1.0a: `/oauth/request_token` → `/oauth/authorize?oauth_token=` → `/oauth/access_token`; consumer key needs the partner agreement. A FOSS app cannot keep a consumer secret private anyway.

## 6. Terms and licensing summary

- User content: CC BY-NC-SA, attribution must link to the theCrag page. Third-party
  publisher content (guidebook descriptions, photos, topos) carries `copyrightID`/`publisherID`
  and separate rights.
- Site terms: no screen scraping; programmatic access through the API; personal,
  non-commercial use.
- API article: caching on a mobile client is "typically" fine, server-side storage is
  not; offline storage (Stage 3) must be negotiated; <10 calls/10 s across all installs.
- Nothing in the terms addresses FOSS explicitly. Contact: support@thecrag.com.

## 7. Prior art

- No existing Android/Kotlin/Flutter client. Only HTML scrapers (`0x49b/thecragloader`), a CSV logbook differ (`dnnr/thecrag-sync`), a Chrome extension (`balicat/shade-on-thecrag`), an abandoned 2011 official JS stub, and `cragpy` (PyPI, personal-key logbook wrapper).
- Official mobile presence: Topo Guru "powered by theCrag" (closed, offline topos are premium), Redpoint Apple Watch app, Chalk (iOS) two-way sync.
- Best FOSS architectural precedent: YacGuide (F-Droid, GPL-3.0, Kotlin + Room, downloads whole regions for offline use).
- Maps: osmdroid is archived; MapLibre Native is active (BSD-2). OSM tile policy forbids bulk prefetch and requires a distinct UA; offline tiles need another source (PMTiles extracts, OpenFreeMap, paid keys).

## 8. Open questions

1. Will theCrag tolerate a FOSS client on the anonweb endpoints? (Ask before release; the terms as written say no.)
2. Is the Referer + session gating stable? It is an implementation detail of the website.
3. Real rate limits for anonweb (none hit in ~80 calls).
4. Topo polyline smoothing needs visual comparison with the site (coordinate space is verified).
5. Where `poipath` (approach paths) has data; whether any anonweb `show=` exposes photos.
6. Whether `cookieAuth=1` works for `ascent/create`, and whether a custom-scheme `oauth_callback` is accepted.

## Caching (checked 2026-10-20)

API (`/api/node/...`, `/api/map/...`) and node page responses carry no
`Cache-Control`, `ETag` or `Expires`; only `Vary: Accept-Encoding` and
`cf-cache-status: DYNAMIC` (pages: `HIT`, with `Last-Modified`). Images on
`image.thecrag.com` send `cache-control: max-age=172800`. The app therefore
stamps `Cache-Control: public, max-age=3600` on successful GETs in a network
interceptor so OkHttp's disk cache keeps them, and retries with
`only-if-cached, max-stale=90d` when the network fails.

## Offline copies (2026-10-25)

Starred areas are not re-modelled: the app pins the raw responses of the exact URLs
the UI requests (node detail with its `show=` list, `show=topo`, the two children
listings, topo images at width 1200) and an application interceptor answers them
from disk. Node bodies come from the batch endpoint above and are split into
`{"data": node}` per id; a body fetched with `show=ancestors,info,location,topo`
parses fine for both the detail and the topo request since unknown keys are
ignored. Topo images 1200 px wide are ~400 kB (`content-type: image/jpeg`,
`max-age=172800`).
