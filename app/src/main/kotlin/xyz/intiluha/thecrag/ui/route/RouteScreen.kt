package xyz.intiluha.thecrag.ui.route

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import xyz.intiluha.thecrag.R
import xyz.intiluha.thecrag.TheCragApp
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.RecentStore
import xyz.intiluha.thecrag.data.repo.TopoRepository
import xyz.intiluha.thecrag.domain.BetaSection
import xyz.intiluha.thecrag.domain.NodeKind
import xyz.intiluha.thecrag.domain.RouteDetail
import xyz.intiluha.thecrag.domain.Topo
import xyz.intiluha.thecrag.ui.common.Attribution
import xyz.intiluha.thecrag.ui.common.Breadcrumbs
import xyz.intiluha.thecrag.ui.common.GradeChip
import xyz.intiluha.thecrag.ui.common.SectionHeader
import xyz.intiluha.thecrag.data.logbook.LogbookRepository
import xyz.intiluha.thecrag.data.logbook.Ascent
import xyz.intiluha.thecrag.data.logbook.TickRequest
import xyz.intiluha.thecrag.data.logbook.TickTypes
import xyz.intiluha.thecrag.ui.logbook.AscentActionsDialog
import xyz.intiluha.thecrag.ui.logbook.RouteAscentRow
import xyz.intiluha.thecrag.ui.logbook.RoutePendingRow
import xyz.intiluha.thecrag.ui.common.OverflowMenu
import xyz.intiluha.thecrag.ui.common.Stars
import xyz.intiluha.thecrag.ui.common.StateBox
import xyz.intiluha.thecrag.ui.common.UiState
import xyz.intiluha.thecrag.ui.common.describe
import xyz.intiluha.thecrag.ui.common.needsLogin
import xyz.intiluha.thecrag.ui.topo.TopoView

class RouteViewModel(
    private val repo: NodeRepository,
    private val topoRepo: TopoRepository,
    private val recents: RecentStore,
    private val id: Long,
) : ViewModel() {
    val state = MutableStateFlow<UiState<RouteDetail>>(UiState.Loading)
    val topos = MutableStateFlow<UiState<List<Topo>>>(UiState.Loading)
    /** True while a reload of a route already on screen is in flight (pull to refresh); the content stays visible. */
    val refreshing = MutableStateFlow(false)

    init { load(false) }

    fun reload() = load(true)

    private fun load(force: Boolean) {
        if (state.value is UiState.Ready) refreshing.value = true else state.value = UiState.Loading
        viewModelScope.launch {
            try {
                loadInto(force)
            } finally {
                refreshing.value = false
            }
        }
    }

    private suspend fun loadInto(force: Boolean) {
        val route = try {
            repo.route(id, force)
        } catch (e: Exception) {
            state.value = UiState.Error(e.describe(), e.needsLogin()); return
        }
        state.value = UiState.Ready(route)
        recents.record(route.id, route.name, NodeKind.ROUTE, listOfNotNull(route.grade, route.ancestors.lastOrNull()?.name).joinToString(" · "))
        topos.value = UiState.Loading
        topos.value = try {
            UiState.Ready(topoRepo.toposFor(id, force))
        } catch (e: Exception) {
            UiState.Error(e.describe(), e.needsLogin())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteScreen(
    routeId: Long, onOpenArea: (Long) -> Unit, onOpenRoute: (Long) -> Unit,
    onFavourites: () -> Unit, onLogbook: () -> Unit, onAccount: () -> Unit, onAbout: () -> Unit,
) {
    val context = LocalContext.current
    val graph = TheCragApp.graph(context)
    val vm: RouteViewModel = viewModel(key = "route/$routeId") { RouteViewModel(graph.nodes, graph.topos, graph.recents, routeId) }
    val state by vm.state.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val topos by vm.topos.collectAsState()
    val route = (state as? UiState.Ready)?.value
    val account by graph.auth.state.collectAsState()
    LaunchedEffect(account) { if (account != null && state is UiState.Error) vm.reload() }
    val myAscents by graph.logbook.ascents.collectAsState()
    val pending by graph.logbook.outbox.collectAsState()
    var showTick by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Ascent?>(null) }
    var editing by remember { mutableStateOf<Ascent?>(null) }
    var selectedPending by remember { mutableStateOf<TickRequest?>(null) }
    var editingPending by remember { mutableStateOf<TickRequest?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(route?.name ?: "", maxLines = 1) },
                actions = {
                    if (route != null) IconButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(route.webUrl)))
                    }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.open_on_thecrag)) }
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
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (route != null) ExtendedFloatingActionButton(
                onClick = { if (account != null) showTick = true else onAccount() },
                icon = { Icon(Icons.Default.Check, null) },
                text = { Text(stringResource(R.string.tick)) },
            )
        },
    ) { padding ->
        if (showTick && route != null) {
            TickSheet(route, graph.logbook, onDismiss = { showTick = false }) { msg ->
                showTick = false
                scope.launch { snackbar.showSnackbar(msg) }
            }
        }
        selected?.let { a ->
            AscentActionsDialog(
                a.routeName, listOfNotNull(a.tickName, a.date, a.cragName).joinToString(" · "), stringResource(R.string.delete),
                onEdit = { editing = a; selected = null },
                onDelete = {
                    selected = null
                    scope.launch {
                        val msg = try { graph.logbook.delete(a.id); "Ascent deleted." } catch (e: Exception) {
                            if (e.needsLogin()) graph.auth.markExpired()
                            e.describe()
                        }
                        snackbar.showSnackbar(msg)
                    }
                },
                onDismiss = { selected = null },
            )
        }
        if (editing != null && route != null) {
            TickSheet(route, graph.logbook, existing = editing, onDismiss = { editing = null }) { msg ->
                editing = null
                scope.launch { snackbar.showSnackbar(msg) }
            }
        }
        selectedPending?.let { p ->
            AscentActionsDialog(
                p.routeName, listOf(TickTypes.name(p.tick), p.date, stringResource(if (p.ascentId != null) R.string.pending_edit else R.string.pending)).joinToString(" · "),
                stringResource(R.string.remove),
                onEdit = { editingPending = p; selectedPending = null },
                onDelete = { graph.logbook.removeFromOutbox(p); selectedPending = null },
                onDismiss = { selectedPending = null },
            )
        }
        if (editingPending != null && route != null) {
            TickSheet(route, graph.logbook, pending = editingPending, onDismiss = { editingPending = null }) { msg ->
                editingPending = null
                scope.launch { snackbar.showSnackbar(msg) }
            }
        }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = vm::reload, modifier = Modifier.padding(padding)) {
            StateBox(state, onRetry = vm::reload, onLogin = onAccount) { r ->
                LazyColumn(Modifier.fillMaxSize()) {
                    item { Breadcrumbs(r.ancestors, onOpenArea) }
                    item {
                        Column(Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                GradeChip(r.grade, r.gradeBand)
                                Spacer(Modifier.width(12.dp))
                                Stars(r.stars)
                                Spacer(Modifier.width(12.dp))
                                r.style?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                            }
                            val facts = buildList {
                                r.gradeContext?.let { add("grade context $it") }
                                r.height?.let { add("$it") }
                                r.bolts?.let { if (it > 0) add("$it bolts") }
                                r.pitches?.let { if (it > 1) add("$it pitches") }
                                add("${r.ascentCount} ascents")
                            }
                            Text(facts.joinToString(" · "), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                            r.firstAscent?.let { Text("FA: $it", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                    // The own ascents of this route, oldest first, with any outbox ticks after them; the
                    // route name is in the header, so each row is just badge, date, gear style, comment.
                    val mine = myAscents.filter { it.routeId == r.id }.sortedWith(LogbookRepository.CHRONOLOGICAL)
                    val minePending = pending.filter { it.routeId == r.id }
                    if (mine.isNotEmpty() || minePending.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.your_ascents)) }
                        items(mine, key = { "a${it.id}" }) { a -> RouteAscentRow(a, routePitches = r.pitches, onLongClick = { selected = a }) }
                        items(minePending, key = { "p${it.createdAt}" }) { p -> RoutePendingRow(p, onLongClick = { selectedPending = p }) }
                        item { Spacer(Modifier.height(8.dp)) }
                    }
                    when (val t = topos) {
                        UiState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
                        is UiState.Error -> item {
                            Text(stringResource(R.string.topos_failed, t.message), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                        is UiState.Ready -> items(t.value, key = { "t${it.id}" }) { topo ->
                            TopoView(
                                topo,
                                selectedRouteId = r.id,
                                onRouteTap = { if (it != r.id) onOpenRoute(it) },
                                onAreaTap = onOpenArea,
                                Modifier.padding(vertical = 4.dp),
                            )
                        }
                    }
                    r.beta.forEach { s -> item { BetaBlock(s) } }
                    item { Attribution() }
                }
            }
        }
    }
}

/**
 * One section of the guide text. The crag's ethic, repeated on every route below it, starts
 * folded to its heading; a tap opens it. The choice lasts as long as the screen.
 */
@Composable
private fun BetaBlock(s: BetaSection) {
    val foldable = s.name.startsWith("Ethic", ignoreCase = true)
    var open by rememberSaveable(s.name) { mutableStateOf(!foldable) }
    Column(Modifier.fillMaxWidth().then(if (foldable) Modifier.clickable { open = !open } else Modifier).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (foldable) {
                Icon(
                    if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    stringResource(if (open) R.string.collapse else R.string.expand), tint = MaterialTheme.colorScheme.outline,
                )
            }
        }
        if (open) {
            Text(s.text, style = MaterialTheme.typography.bodyMedium)
            s.publisher?.let { Text("Source: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
        }
    }
}
