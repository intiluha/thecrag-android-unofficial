package xyz.intiluha.thecrag.domain

/**
 * The grades a list of routes or ascents is narrowed to: [from] and harder, up to [to], both included, either
 * end open. The ends are grades of the climber's preferred system; a route is compared by its score on theCrag's
 * internal scale, so it is converted whatever system it is graded in. A route without a grade is left out as
 * soon as either end is set.
 */
data class GradeRange(val from: GradeStep? = null, val to: GradeStep? = null) {
    val active: Boolean get() = from != null || to != null

    fun matches(score: Int?): Boolean =
        !active || (score != null && (from == null || score >= from.lo) && (to == null || score <= to.hi))

    /** Sets the lower end; an upper end below it moves up to it, so the range never turns empty by itself. */
    fun withFrom(step: GradeStep?): GradeRange = GradeRange(step, if (step != null && to != null && to.hi < step.hi) step else to)

    /** Sets the upper end; a lower end above it moves down to it. */
    fun withTo(step: GradeStep?): GradeRange = GradeRange(if (step != null && from != null && from.lo > step.lo) step else from, step)
}
