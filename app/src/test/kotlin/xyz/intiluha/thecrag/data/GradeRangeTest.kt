package xyz.intiluha.thecrag.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.intiluha.thecrag.data.remote.KeyValueStore
import xyz.intiluha.thecrag.data.repo.Settings
import xyz.intiluha.thecrag.domain.GradeRange
import xyz.intiluha.thecrag.domain.GradeStep
import xyz.intiluha.thecrag.domain.GradeSystems

class GradeRangeTest {
    private fun step(system: String, grade: String): GradeStep = GradeSystems.byId(system).grades.first { it.grade == grade }

    /** Scores as theCrag gives them for Australian grades: the middle of `rawGrade`. */
    private val au = mapOf("21" to 242, "23" to 276, "24" to 292, "25" to 307, "27" to 332)

    private fun kept(r: GradeRange) = au.filterValues(r::matches).keys.toList()

    @Test
    fun everySystemsGradesFollowOneAnotherWithoutAGap() {
        GradeSystems.all.forEach { s ->
            assertTrue(s.id, s.grades.size > 5)
            s.grades.zipWithNext { a, b -> assertEquals("${s.id} ${a.grade} to ${b.grade}", a.hi + 1, b.lo) }
        }
    }

    @Test
    fun anOpenRangeKeepsEverythingUngradedIncluded() {
        assertFalse(GradeRange().active)
        assertTrue(GradeRange().matches(null))
        assertEquals(au.keys.toList(), kept(GradeRange()))
    }

    @Test
    fun aRangeInOneSystemFiltersRoutesGradedInAnother() {
        // French 7a is 272 to 286 and 7b 301 to 313: Australian 23 and 25 are in, 24 (7a+) between them too.
        assertEquals(listOf("23", "24", "25"), kept(GradeRange(step("FR", "7a"), step("FR", "7b"))))
        assertEquals(listOf("23", "24", "25", "27"), kept(GradeRange(from = step("FR", "7a"))))
        assertEquals(listOf("21", "23"), kept(GradeRange(to = step("FR", "7a"))))
        assertEquals(listOf("23"), kept(GradeRange(step("FR", "7a"), step("FR", "7a"))))
        assertEquals(listOf("25"), kept(GradeRange(step("YDS", "5.12b"), step("YDS", "5.12b"))))
        assertFalse(GradeRange(from = step("FR", "7a")).matches(null))
    }

    @Test
    fun movingOneEndPastTheOtherTakesTheOtherAlong() {
        val r = GradeRange(step("FR", "6a"), step("FR", "6c"))
        assertEquals(GradeRange(step("FR", "7a"), step("FR", "7a")), r.withFrom(step("FR", "7a")))
        assertEquals(GradeRange(step("FR", "5c"), step("FR", "5c")), r.withTo(step("FR", "5c")))
        assertEquals(GradeRange(step("FR", "6b"), step("FR", "6c")), r.withFrom(step("FR", "6b")))
        assertEquals(GradeRange(to = step("FR", "6c")), r.withFrom(null))
    }

    @Test
    fun theEndsOfferedAreThePreferredSystemsGradesTheListSpans() {
        assertEquals(listOf("6b+", "6c", "6c+", "7a", "7a+", "7b", "7b+", "7c"), GradeSystems.byId("FR").spanning(au.values).map { it.grade })
        assertEquals(listOf("21", "22", "23", "24", "25", "26", "27"), GradeSystems.byId("AU").spanning(au.values).map { it.grade })
        assertTrue(GradeSystems.byId("FR").spanning(emptyList()).isEmpty())
        // Off the top of the system (a V17 boulder for French grades): its last grade.
        assertEquals(listOf("9c"), GradeSystems.byId("FR").spanning(listOf(509)).map { it.grade })
    }

    @Test
    fun aGradesTextIsPlacedOnTheScale() {
        assertEquals(279, GradeSystems.score("7a"))
        assertEquals(332, GradeSystems.score("7A"))
        assertEquals(276, GradeSystems.score("23"))
        assertEquals(213, GradeSystems.score("E1 5b"))
        assertEquals(207, GradeSystems.score(" 5.10b "))
        assertNull(GradeSystems.score("hard"))
        assertNull(GradeSystems.score(null))
    }

    @Test
    fun thePreferredSystemIsFrenchUntilChosenAndIsKept() {
        val kept = HashMap<String, String>()
        val store = object : KeyValueStore {
            override fun get(key: String) = kept[key]
            override fun put(key: String, value: String) { kept[key] = value }
        }
        assertEquals("FR", Settings(store).gradeSystem.value.id)
        Settings(store).setGradeSystem("YDS")
        assertEquals("YDS", Settings(store).gradeSystem.value.id)
        Settings(store).setGradeSystem("nonsense")
        assertEquals("FR", Settings(store).gradeSystem.value.id)
    }
}
