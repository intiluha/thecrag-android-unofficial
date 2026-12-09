package xyz.intiluha.thecrag.data.logbook

import xyz.intiluha.thecrag.domain.GradeRange
import xyz.intiluha.thecrag.domain.GradeSystems

/**
 * What the logbook list is narrowed to. Every part left at its default lets everything through, and the
 * parts combine with "and". The styles and tick types offered come from the logbook itself ([styles], [ticks]);
 * the grades are those of the climber's preferred grade system that the logbook's routes span ([scores]).
 */
data class LogbookFilter(
    /** Only clean ascents of the whole route: what the route lists count as climbed. */
    val sendsOnly: Boolean = false,
    /** Only routes graded within this range. An ascent whose route has no known grade is left out once an end is set. */
    val grades: GradeRange = GradeRange(),
    /** Gear styles climbed in, as [TickTypes.apiGearStyle] spells them; empty for any. */
    val styles: Set<String> = emptySet(),
    /** Tick labels, lower case; empty for any. */
    val ticks: Set<String> = emptySet(),
) {
    val active: Boolean get() = sendsOnly || grades.active || styles.isNotEmpty() || ticks.isNotEmpty()

    fun matches(a: Ascent): Boolean =
        (!sendsOnly || isSend(a)) &&
            grades.matches(score(a)) &&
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

        /**
         * Where the ascent's route sits on the internal grade scale: the score theCrag sent, or, for an entry
         * that came with the grade's text only, the place of that text in theCrag's grade tables.
         */
        fun score(a: Ascent): Int? = a.gradeScore ?: GradeSystems.score(a.grade)

        /** The scores of the logbook's graded routes: what the grade filter's ends are cut to. */
        fun scores(ascents: List<Ascent>): List<Int> = ascents.mapNotNull(::score)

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
