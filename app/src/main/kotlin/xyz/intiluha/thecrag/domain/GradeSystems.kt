package xyz.intiluha.thecrag.domain

/** A grade of one grade system with its range on theCrag's internal scale, which all systems share (FR `7a` is 272 to 286). */
data class GradeStep(val grade: String, val lo: Int, val hi: Int)

/** A grade system (`FR`, `AU`, …) with its grades, easiest first; their ranges follow one another without a gap. */
class GradeSystem(val id: String, val name: String, val grades: List<GradeStep>) {
    /**
     * The grades of this system that the routes with these internal [scores] fall into, with every grade between
     * the easiest and the hardest: the ends a filter over those routes can be set to. A score off either end of
     * the system counts as its first or last grade.
     */
    fun spanning(scores: Collection<Int>): List<GradeStep> {
        if (scores.isEmpty()) return emptyList()
        return grades.subList(indexOf(scores.min()), indexOf(scores.max()) + 1)
    }

    private fun indexOf(score: Int): Int = grades.indexOfFirst { score <= it.hi }.let { if (it < 0) grades.lastIndex else it }
}

/**
 * The grade systems a climber can choose to filter in. The table is a copy of theCrag's own (`GradeTables.kt`),
 * so a grade converts here as it does on the website.
 */
object GradeSystems {
    const val DEFAULT = "FR"

    val all: List<GradeSystem> = GRADE_TABLES.map { (id, name, grades) ->
        GradeSystem(id, name, grades.split(',').map { g ->
            val (lo, hi) = g.substringAfterLast(':').split('-').map(String::toInt)
            GradeStep(g.substringBeforeLast(':'), lo, hi)
        })
    }

    fun byId(id: String?): GradeSystem = all.firstOrNull { it.id == id } ?: all.first { it.id == DEFAULT }

    /**
     * Where a grade given only as text sits on the internal scale: the middle of its range in the first system
     * that has such a grade. For entries that come without a score. A guess where systems share a spelling
     * (`23` is Australian before it is South African); a compound grade (`E1 5b`) goes by its first part.
     */
    fun score(grade: String?): Int? {
        val text = grade?.trim()?.ifEmpty { null } ?: return null
        fun find(t: String) = all.firstNotNullOfOrNull { s -> s.grades.firstOrNull { it.grade == t } }?.let { Math.round((it.lo + it.hi) / 2.0).toInt() }
        return find(text) ?: find(text.substringBefore(' '))
    }
}
