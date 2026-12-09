package xyz.intiluha.thecrag.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import xyz.intiluha.thecrag.data.repo.NodeRepository
import xyz.intiluha.thecrag.data.repo.RecentStore
import xyz.intiluha.thecrag.data.repo.TopoRepository
import xyz.intiluha.thecrag.domain.AreaDetail
import xyz.intiluha.thecrag.domain.NodeKind
import xyz.intiluha.thecrag.domain.Topo
import xyz.intiluha.thecrag.ui.common.UiState
import xyz.intiluha.thecrag.ui.common.describe
import xyz.intiluha.thecrag.ui.common.needsLogin

private const val WARM_LIMIT = 80

class AreaViewModel(
    private val repo: NodeRepository,
    private val topoRepo: TopoRepository,
    private val recents: RecentStore,
    private val id: Long,
) : ViewModel() {
    private val _state = MutableStateFlow<UiState<AreaDetail>>(UiState.Loading)
    val state: StateFlow<UiState<AreaDetail>> = _state
    private val _topos = MutableStateFlow<UiState<List<Topo>>>(UiState.Ready(emptyList()))
    val topos: StateFlow<UiState<List<Topo>>> = _topos
    /** True while a reload of an area already on screen is in flight (pull to refresh); the content stays visible. */
    val refreshing = MutableStateFlow(false)

    init { load(force = false) }

    fun reload() = load(force = true)

    private fun load(force: Boolean) {
        if (_state.value is UiState.Ready) refreshing.value = true else _state.value = UiState.Loading
        viewModelScope.launch {
            try {
                loadInto(force)
            } finally {
                refreshing.value = false
            }
        }
    }

    private suspend fun loadInto(force: Boolean) {
        val area = try {
            repo.area(id, force)
        } catch (e: Exception) {
            _state.value = UiState.Error(e.describe(), e.needsLogin()); return
        }
        _state.value = UiState.Ready(area)
        // The routes listed are what gets opened next: read ahead those the device holds (all of them in a
        // downloaded crag), without the network, so that a route page opens complete.
        val listed = area.routes.take(WARM_LIMIT).map { it.id }
        if (listed.isNotEmpty()) viewModelScope.launch { repo.warmRoutes(listed); topoRepo.warm(listed) }
        recents.record(area.id, area.name, NodeKind.AREA, listOfNotNull(area.subType, area.ancestors.lastOrNull()?.name).joinToString(" · "))
        if (area.numberTopos > 0) {
            _topos.value = UiState.Loading
            _topos.value = try {
                UiState.Ready(topoRepo.toposFor(id, force))
            } catch (e: Exception) {
                UiState.Error(e.describe(), e.needsLogin())
            }
        } else {
            _topos.value = UiState.Ready(emptyList())
        }
    }
}
