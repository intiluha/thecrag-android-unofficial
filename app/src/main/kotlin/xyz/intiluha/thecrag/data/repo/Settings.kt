package xyz.intiluha.thecrag.data.repo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import xyz.intiluha.thecrag.data.remote.KeyValueStore
import xyz.intiluha.thecrag.domain.GradeSystem
import xyz.intiluha.thecrag.domain.GradeSystems

/** The climber's choices that outlive the app, kept in preferences. */
class Settings(private val store: KeyValueStore) {
    private val _gradeSystem = MutableStateFlow(GradeSystems.byId(store.get(GRADE_SYSTEM)))

    /** The grade system the grade filters offer their ends in; French until chosen. */
    val gradeSystem: StateFlow<GradeSystem> = _gradeSystem

    fun setGradeSystem(id: String) {
        _gradeSystem.value = GradeSystems.byId(id)
        store.put(GRADE_SYSTEM, _gradeSystem.value.id)
    }

    companion object {
        const val GRADE_SYSTEM = "thecrag.gradeSystem"
    }
}
