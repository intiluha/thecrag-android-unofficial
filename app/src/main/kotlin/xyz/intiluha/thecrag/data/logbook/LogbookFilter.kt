package xyz.intiluha.thecrag.data.logbook

/** A grade the logbook can be cut at: its text and where it sits on theCrag's internal scale ([Ascent.gradeScore]). */
data class GradeStep(val grade: String, val score: Int)

/**
 * What the logbook list is narrowed to. Every part left at its default lets everything through, and the
 * parts combine with "and". The choices offered for each part come from the logbook itself
 * ([grades], [styles], [ticks]), so they are always in the grade systems and styles the climber uses.
 */
data class LogbookFilter(
    /** Only clean ascents of the whole route: what the route lists count as climbed. */
    val sendsOnly: Boolean = false,
    /** Only routes graded this or harder. An ascent whose route has no known grade score is left out. */
    val minGrade: GradeStep? = null,
    /** Gear styles climbed in, as [TickTypes.apiGearStyle] spells them; empty for any. */
    val styles: Set<String> = emptySet(),
    /** Tick labels, lower case; empty for any. */
    val ticks: Set<String> = emptySet(),
) {
    val active: Boolean get() = sendsOnly || minGrade != null || styles.isNotEmpty() || ticks.isNotEmpty()

    fun matches(a: Ascent): Boolean =
        (!sendsOnly || isSend(a)) &&
            (minGrade == null || (a.gradeScore ?: Int.MIN_VALUE) >= minGrade.score) &&
            (styles.isEmpty() || style(a) in styles) &&
            (ticks.isEmpty() || a.tick.lowercase() in ticks)

    /** Turning "sends only" on drops the chosen tick types that are not sends, so the two never contradict each other. */
    fun withSendsOnly(on: Boolean): LogbookFilter = copy(sendsOnly = on, ticks = if (on) ticks.filter(TickTypes::isSend).toSet() else ticks)

    fun toggleStyle(style: String): LogbookFilter = copy(styles = styles.toggled(style))
    fun toggleTick(tick: String): LogbookFilter = copy(ticks = ticks.toggled(tick))

    private fun <T> Set<T>.toggled(item: T): Set<T> = if (item in this) this - item else this + item

    companion object {
        fun isSend(a: Ascent): Boolean = TickTypes.isSend(a.tick) && !Pitches.isPartial(a.pitchNumbers, a.routePitches)

        fun style(a: Ascent): String? = a.gearStyle?.let(TickTypes::apiGearStyle)?.ifBlank { null }

        /** `top-rope` as `Top rope`. */
        fun styleName(style: String): String = style.replace('-', ' ').replaceFirstChar { it.uppercase() }

        /** The grades in the logbook that have a score, hardest first. */
        fun grades(ascents: List<Ascent>): List<GradeStep> =
            ascents.mapNotNull { a -> a.grade?.let { g -> a.gradeScore?.let { GradeStep(g, it) } } }
                .groupBy { it.grade }.map { (grade, steps) -> GradeStep(grade, steps.minOf { it.score }) }
                .sortedWith(compareByDescending<GradeStep> { it.score }.thenBy { it.grade })

        /** The gear styles in the logbook, the most used first. */
        fun styles(ascents: List<Ascent>): List<String> =
            ascents.mapNotNull(::style).groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }

        /** The tick types in the logbook as label to name, the most used first; with [sendsOnly] just those that are sends. */
        fun ticks(ascents: List<Ascent>, sendsOnly: Boolean): List<Pair<String, String>> =
            ascents.filter { !sendsOnly || TickTypes.isSend(it.tick) }.groupBy { it.tick.lowercase() }.entries
                .sortedWith(compareByDescending<Map.Entry<String, List<Ascent>>> { it.value.size }.thenBy { it.key })
                .map { (label, list) -> label to list.first().tickName }
    }
}
