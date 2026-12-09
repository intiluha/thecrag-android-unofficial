package xyz.intiluha.thecrag.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.intiluha.thecrag.data.logbook.Ascent
import xyz.intiluha.thecrag.domain.GradeRange
import xyz.intiluha.thecrag.domain.GradeStep
import xyz.intiluha.thecrag.domain.GradeSystems
import xyz.intiluha.thecrag.data.logbook.LogbookFilter
import xyz.intiluha.thecrag.data.logbook.PitchTick

class LogbookFilterTest {
    private fun ascent(id: Long, grade: String?, score: Int?, tick: String, style: String? = "sport") =
        Ascent(id, 100 + id, "R$id", grade, 3, tick, tick.replaceFirstChar { it.uppercase() }, style, "2026-10-0$id", null, "Crag", gradeScore = score)

    private val book = listOf(
        ascent(1, "7b", 307, "redpoint"),
        ascent(2, "7a+", 294, "dog"),
        ascent(3, "7a+", 294, "onsight", "trad"),
        ascent(4, "7a", 279, "flash", "toprope"),
        ascent(5, "6c", 258, "attempt"),
        ascent(6, null, null, "redpoint", null),
    )

    private fun fr(grade: String): GradeStep = GradeSystems.byId("FR").grades.first { it.grade == grade }

    private fun ids(f: LogbookFilter) = book.filter(f::matches).map { it.id }

    @Test
    fun nothingChosenLetsEverythingThrough() {
        assertFalse(LogbookFilter().active)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), ids(LogbookFilter()))
    }

    @Test
    fun sendsOnlyKeepsCleanAscentsOfTheWholeRoute() {
        assertEquals(listOf(1L, 3L, 4L, 6L), ids(LogbookFilter(sendsOnly = true)))
        val firstPitchOnly = ascent(7, "6a", 220, "onsight").copy(pitches = listOf(PitchTick(1)), routePitches = 3)
        assertFalse(LogbookFilter(sendsOnly = true).matches(firstPitchOnly))
        assertTrue(LogbookFilter().matches(firstPitchOnly))
    }

    @Test
    fun gradeRangeKeepsItsGradesAndDropsUngraded() {
        assertEquals(listOf(1L, 2L, 3L), ids(LogbookFilter(grades = GradeRange(from = fr("7a+")))))
        assertEquals(listOf(2L, 3L, 4L), ids(LogbookFilter(grades = GradeRange(fr("7a"), fr("7a+")))))
        assertEquals(listOf(4L, 5L), ids(LogbookFilter(grades = GradeRange(to = fr("7a")))))
    }

    /** theCrag's listing may give a route's grade as text only: the filter then places it by the grade tables. */
    @Test
    fun anAscentWithoutAScoreIsPlacedByItsGradeText() {
        val bare = ascent(8, "7a+", null, "redpoint")
        assertEquals(294, LogbookFilter.score(bare))
        assertTrue(LogbookFilter(grades = GradeRange(fr("7a+"), fr("7a+"))).matches(bare))
        assertFalse(LogbookFilter(grades = GradeRange(from = fr("7b"))).matches(bare))
    }

    @Test
    fun stylesAndTicksAreAnyOfTheChosenAndCombineWithTheRest() {
        assertEquals(listOf(3L, 4L), ids(LogbookFilter(styles = setOf("trad", "top-rope"))))
        assertEquals(listOf(1L, 2L, 6L), ids(LogbookFilter(ticks = setOf("redpoint", "dog"))))
        assertEquals(listOf(1L), ids(LogbookFilter(sendsOnly = true, grades = GradeRange(from = fr("7a")), styles = setOf("sport"), ticks = setOf("redpoint"))))
    }

    @Test
    fun sendsOnlyDropsChosenTicksThatAreNotSendsAndNarrowsTheChoice() {
        val f = LogbookFilter(ticks = setOf("redpoint", "dog")).withSendsOnly(true)
        assertEquals(setOf("redpoint"), f.ticks)
        assertEquals(listOf(1L, 6L), ids(f))
        assertEquals(listOf("redpoint", "flash", "onsight"), LogbookFilter.ticks(book, sendsOnly = true).map { it.first })
        assertEquals(listOf("redpoint", "attempt", "dog", "flash", "onsight"), LogbookFilter.ticks(book, sendsOnly = false).map { it.first })
        assertEquals(setOf("redpoint", "dog"), f.withSendsOnly(false).toggleTick("dog").ticks)
    }

    @Test
    fun choicesComeFromTheLogbook() {
        assertEquals(listOf("6c+", "7a", "7a+", "7b"), GradeSystems.byId("FR").spanning(LogbookFilter.scores(book)).map { it.grade })
        assertEquals(listOf("sport", "top-rope", "trad"), LogbookFilter.styles(book))
        assertEquals("Top rope", LogbookFilter.styleName("top-rope"))
    }
}
