package xyz.intiluha.thecrag.ui.browse

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import xyz.intiluha.thecrag.R
import xyz.intiluha.thecrag.TheCragApp
import xyz.intiluha.thecrag.data.logbook.Ascent
import xyz.intiluha.thecrag.data.logbook.LogbookRepository
import xyz.intiluha.thecrag.data.offline.FavouriteDownloadWorker
import xyz.intiluha.thecrag.data.offline.FavouritesRepository
import xyz.intiluha.thecrag.data.repo.RecentItem
import xyz.intiluha.thecrag.domain.AreaDetail
import xyz.intiluha.thecrag.domain.AreaSummary
import xyz.intiluha.thecrag.domain.LatLon
import xyz.intiluha.thecrag.domain.NodeKind
import xyz.intiluha.thecrag.domain.RouteSummary
import xyz.intiluha.thecrag.domain.Topo
import xyz.intiluha.thecrag.domain.WORLD_ID
import xyz.intiluha.thecrag.ui.common.Attribution
import xyz.intiluha.thecrag.domain.GradeRange
import xyz.intiluha.thecrag.ui.common.Breadcrumbs
import xyz.intiluha.thecrag.domain.GradeSystem
import xyz.intiluha.thecrag.ui.common.GradeRangeChips
import xyz.intiluha.thecrag.ui.common.GradeRangeSaver
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.LocalContentColor
import xyz.intiluha.thecrag.ui.common.GradeChip
import xyz.intiluha.thecrag.ui.common.OverflowMenu
import xyz.intiluha.thecrag.ui.common.SectionHeader
import xyz.intiluha.thecrag.ui.common.Stars
import xyz.intiluha.thecrag.ui.common.StateBox
import xyz.intiluha.thecrag.ui.common.UiState
import xyz.intiluha.thecrag.ui.common.formatBytes
import xyz.intiluha.thecrag.ui.logbook.AscentBadges
import xyz.intiluha.thecrag.ui.topo.TopoView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AreaScreen(
    areaId: Long,
    onOpenArea: (Long) -> Unit,
    onOpenRoute: (Long) -> Unit,
    onSearch: (ancestorId: Long, ancestorName: String) -> Unit,
    onOpenMap: (LatLon?, Int) -> Unit,
    onAbout: () -> Unit,
    onFavourites: () -> Unit,
    onLogbook: () -> Unit,
    onAccount: () -> Unit,
) {
    val context = LocalContext.current
    val graph = TheCragApp.graph(context)
    val vm: AreaViewModel = viewModel(key = "area/$areaId") { AreaViewModel(graph.nodes, graph.topos, graph.recents, areaId) }
    val state by vm.state.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val topos by vm.topos.collectAsState()
    val recents by graph.recents.items.collectAsState()
    val favourites by graph.favourites.favourites.collectAsState()
    val account by graph.auth.state.collectAsState()
    // Coming back from a successful login: load what the anonymous attempt could not.
    LaunchedEffect(account) { if (account != null && state is UiState.Error) vm.reload() }
    val ascents by graph.logbook.ascents.collectAsState()
    // Offline: which nodes the device can open (pinned or HTTP-cached); null online, so nothing is dimmed.
    val online by graph.connectivity.online.collectAsState()
    var available by remember { mutableStateOf<Set<Long>?>(null) }
    LaunchedEffect(online, areaId) { available = if (online) null else graph.availability.availableNodeIds() }
    val ascentsByRoute = remember(ascents) { LogbookRepository.ascentsByRoute(ascents) }
    // A view of the list, not a setting: nothing stored, survives rotation only.
    var unclimbedOnly by rememberSaveable { mutableStateOf(false) }
    var grades by rememberSaveable(stateSaver = GradeRangeSaver) { mutableStateOf(GradeRange()) }
    val gradeSystem by graph.settings.gradeSystem.collectAsState()
    val area = (state as? UiState.Ready)?.value
    // The routes' pitch counts tell a first-pitch-only send from one of the whole route.
    val sentIds = remember(ascents, area) {
        LogbookRepository.sentRouteIds(ascents, area?.routes.orEmpty().mapNotNull { r -> r.pitches?.let { r.id to it } }.toMap())
    }
    val title = area?.name ?: stringResource(R.string.world)
    val starred = favourites.any { it.id == areaId }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var confirmStar by remember { mutableStateOf(false) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val tooLarge = area?.let { stringResource(R.string.offline_too_large, it.name, it.numberRoutes, FavouritesRepository.MAX_ROUTES) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                actions = {
                    if (area != null && area.id != WORLD_ID) {
                        IconButton(onClick = {
                            when {
                                starred -> onFavourites()
                                area.numberRoutes > FavouritesRepository.MAX_ROUTES -> scope.launch { snackbar.showSnackbar(tooLarge ?: "") }
                                else -> confirmStar = true
                            }
                        }) {
                            Icon(
                                if (starred) Icons.Default.Star else Icons.Default.StarBorder,
                                stringResource(if (starred) R.string.starred else R.string.star),
                            )
                        }
                    }
                    if (area != null && (area.location != null || area.id == WORLD_ID)) {
                        IconButton(onClick = { onOpenMap(area.location, mapZoomFor(area.subType)) }) { Icon(Icons.Default.Map, "Map") }
                    }
                    IconButton(onClick = { onSearch(areaId, title) }) { Icon(Icons.Default.Search, stringResource(R.string.search)) }
                    OverflowMenu(
                        stringResource(R.string.refresh) to vm::reload,
                        stringResource(R.string.offline) to onFavourites,
                        stringResource(R.string.logbook) to onLogbook,
                        stringResource(R.string.account) to onAccount,
                        stringResource(R.string.about) to onAbout,
                    )
                },
            )
        },
    ) { padding ->
        // Pull down at the top of the list to reload, with the usual indicator; letting go early cancels.
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = vm::reload, modifier = Modifier.padding(padding)) {
            StateBox(state, onRetry = vm::reload, onLogin = onAccount) { a ->
                AreaBody(
                    a, topos, if (a.id == WORLD_ID) recents else emptyList(), onOpenArea, onOpenRoute,
                    if (ascents.isEmpty()) null else sentIds, ascentsByRoute, unclimbedOnly, { unclimbedOnly = it }, gradeSystem, grades, { grades = it }, available, Modifier,
                )
            }
        }
    }

    if (confirmStar && area != null) {
        val size = formatBytes(FavouritesRepository.estimateBytes(area.numberRoutes, area.numberTopos))
        AlertDialog(
            onDismissRequest = { confirmStar = false },
            title = { Text(stringResource(R.string.offline_confirm_title, area.name)) },
            text = { Text(stringResource(R.string.offline_confirm, area.numberRoutes, area.numberTopos, size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmStar = false
                    graph.favourites.add(area)
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    FavouriteDownloadWorker.enqueue(context, area.id, refresh = false)
                }) { Text(stringResource(R.string.download)) }
            },
            dismissButton = { TextButton(onClick = { confirmStar = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun AreaBody(
    area: AreaDetail,
    topos: UiState<List<Topo>>,
    recents: List<RecentItem>,
    onOpenArea: (Long) -> Unit,
    onOpenRoute: (Long) -> Unit,
    /** Routes with a clean ascent in the logbook; null when there is no logbook, which hides the view switch. */
    sentIds: Set<Long>?,
    ascentsByRoute: Map<Long, List<Ascent>>,
    unclimbedOnly: Boolean,
    onUnclimbedOnly: (Boolean) -> Unit,
    gradeSystem: GradeSystem,
    grades: GradeRange,
    onGrades: (GradeRange) -> Unit,
    /** Nodes the device can open while offline; null when online or not yet known, which dims nothing. */
    available: Set<Long>?,
    modifier: Modifier,
) {
    LazyColumn(modifier.fillMaxSize()) {
        item { Breadcrumbs(area.ancestors, onOpenArea) }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(area.subType, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                val stats = buildList {
                    add("${area.numberRoutes} routes")
                    if (area.numberTopos > 0) add("${area.numberTopos} topos")
                    area.averageHeight?.let { add("avg $it") }
                    if (area.ascentCount > 0) add("${area.ascentCount} ascents")
                }
                Text(stats.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                area.blurb?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
        if (recents.isNotEmpty()) {
            // One tinted card, so the places you came from do not read as more children of the World.
            item(key = "recents") {
                Surface(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.History, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.recent), style = MaterialTheme.typography.labelLarge)
                        }
                        recents.forEach { r ->
                            Dimmed(available, r.id) { RecentCardRow(r) { if (r.kind == NodeKind.ROUTE) onOpenRoute(r.id) else onOpenArea(r.id) } }
                        }
                    }
                }
            }
        }
        when (val t = topos) {
            UiState.Loading -> item {
                Column {
                    SectionHeader(stringResource(R.string.topos))
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            is UiState.Error -> item {
                Column {
                    SectionHeader(stringResource(R.string.topos))
                    Text(stringResource(R.string.topos_failed, t.message), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            is UiState.Ready -> if (t.value.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.topos)) }
                items(t.value, key = { "t${it.id}" }) { topo ->
                    TopoView(topo, selectedRouteId = null, onRouteTap = onOpenRoute, onAreaTap = onOpenArea, Modifier.padding(vertical = 4.dp))
                }
            }
        }
        if (area.subAreas.isNotEmpty()) {
            item { SectionHeader("Areas") }
            items(area.subAreas, key = { "a${it.id}" }) { a -> Dimmed(available, a.id) { AreaRow(a) { onOpenArea(a.id) } } }
        }
        if (area.routes.isNotEmpty()) {
            val unclimbed = if (unclimbedOnly && sentIds != null) area.routes.filter { it.id !in sentIds } else area.routes
            val shown = unclimbed.filter { grades.matches(it.gradeScore) }
            item { RoutesHeader(sentIds != null, unclimbedOnly, onUnclimbedOnly, area.routes, shown.size, gradeSystem, grades, onGrades) }
            if (shown.isEmpty()) {
                item {
                    Text(
                        stringResource(if (unclimbed.isEmpty()) R.string.all_climbed else R.string.no_route_in_grades),
                        Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            items(shown, key = { "r${it.id}" }) { r -> Dimmed(available, r.id) { RouteRow(r, ascentsByRoute[r.id].orEmpty()) { onOpenRoute(r.id) } } }
        }
        area.beta.forEach { section ->
            item {
                Column(Modifier.padding(16.dp)) {
                    Text(section.name, style = MaterialTheme.typography.titleSmall)
                    Text(section.text, style = MaterialTheme.typography.bodyMedium)
                    section.publisher?.let { Text("Source: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                }
            }
        }
        item { Attribution() }
    }
}

/** A recent place inside the card: an icon for area or route, the name, and its one line of context to the right. */
@Composable
private fun RecentCardRow(item: RecentItem, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (item.kind == NodeKind.ROUTE) Icons.Default.Timeline else Icons.Default.Landscape, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        item.detail?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, Modifier.widthIn(max = 160.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Draws [content] at reduced alpha when offline and node [id] is not on the device; still clickable. */
@Composable
private fun Dimmed(available: Set<Long>?, id: Long, content: @Composable () -> Unit) {
    Box(if (available != null && id !in available) Modifier.alpha(0.38f) else Modifier) { content() }
}

/**
 * "Routes" with, once a logbook is loaded, a two-way view of the list: all routes, or only
 * those without a clean ascent. The filter icon beside the title unfolds a grade range for the list:
 * a lowest and a highest grade in the climber's preferred grade [system], chosen among the grades [routes] span
 * once converted to it. While a range is set, a line says
 * how many routes are [shown] and offers to clear it, which folds the range away again.
 * Views, not settings: nothing is stored.
 */
@Composable
private fun RoutesHeader(
    hasLogbook: Boolean, unclimbedOnly: Boolean, onUnclimbedOnly: (Boolean) -> Unit,
    routes: List<RouteSummary>, shown: Int, system: GradeSystem, grades: GradeRange, onGrades: (GradeRange) -> Unit,
) {
    val steps = remember(routes, system) { system.spanning(routes.mapNotNull { it.gradeScore }) }
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Routes",
                Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (steps.isNotEmpty() || grades.active) {
                IconButton(onClick = { open = !open }, Modifier.padding(top = 8.dp)) {
                    Icon(
                        Icons.Default.FilterList, stringResource(R.string.filter_by_grade),
                        tint = if (grades.active) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (hasLogbook) {
                SingleChoiceSegmentedButtonRow(Modifier.padding(end = 16.dp, top = 8.dp)) {
                    SegmentedButton(
                        selected = !unclimbedOnly,
                        onClick = { onUnclimbedOnly(false) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text(stringResource(R.string.view_all)) }
                    SegmentedButton(
                        selected = unclimbedOnly,
                        onClick = { onUnclimbedOnly(true) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text(stringResource(R.string.view_unclimbed)) }
                }
            }
        }
        if (open) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GradeRangeChips(steps, grades, onGrades)
            }
        }
        // Shown with the chips folded too, so a narrowed list never passes for the whole crag.
        if (grades.active) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.route_count, shown, routes.size), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline,
                )
                TextButton(onClick = { onGrades(GradeRange()); open = false }) { Text(stringResource(R.string.filter_clear)) }
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun AreaRow(a: AreaSummary, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        headlineContent = { Text(a.name) },
        supportingContent = {
            val parts = buildList {
                add(a.subType)
                if (a.numberRoutes > 0) add("${a.numberRoutes} routes")
                if (a.hasTopo) add("topo")
            }
            Text(parts.joinToString(" · "))
        },
    )
}

@Composable
private fun RouteRow(r: RouteSummary, myAscents: List<Ascent>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(r.label ?: "", Modifier.width(32.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
        GradeChip(r.grade, r.gradeBand, Modifier.width(56.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            val parts = buildList {
                r.style?.let { add(it) }
                r.height?.let { add(it.toString()) }
                r.bolts?.let { if (it > 0) add("$it bolts") }
                r.pitches?.let { if (it > 1) add("$it pitches") }
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
        if (myAscents.isNotEmpty()) AscentBadges(myAscents, Modifier.padding(end = 8.dp))
        Stars(r.stars)
    }
}

/** A sensible starting zoom when opening the map from an area of this kind. */
fun mapZoomFor(subType: String): Int = when (subType) {
    "Region" -> 5
    "Crag", "Cliff", "Sector", "Boulder", "Field", "Wall" -> 14
    else -> 11
}
