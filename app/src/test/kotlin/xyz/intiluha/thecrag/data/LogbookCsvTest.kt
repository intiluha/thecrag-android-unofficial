package xyz.intiluha.thecrag.data

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.intiluha.thecrag.data.logbook.Ascent
import xyz.intiluha.thecrag.data.logbook.LogbookCsv
import xyz.intiluha.thecrag.data.logbook.PitchTick

class LogbookCsvTest {
    private fun ascent(id: Long, date: String?, name: String, comment: String?) =
        Ascent(id, 100L + id, name, "6a+", 3, "RP", "Red point", "sport", date, comment, "Ohanavan, West")

    @Test
    fun quotesCommasQuotesAndNewlinesAndSortsNewestFirst() {
        val csv = LogbookCsv.toString(
            listOf(
                ascent(1, "2026-10-01", "Plain", null),
                ascent(2, "2026-10-20", "Say \"hi\", now", "two\nlines"),
                ascent(3, null, "No date", ""),
            ),
        )
        val lines = csv.split("\r\n")
        assertEquals("date,route,grade,tick,tick_name,gear_style,crag,comment,climbed_with,route_id,ascent_id,pitches,quality,my_grade", lines[0])
        assertEquals("2026-10-20,\"Say \"\"hi\"\", now\",6a+,RP,Red point,sport,\"Ohanavan, West\",\"two\nlines\",,102,2,,,", lines[1])
        assertEquals("2026-10-01,Plain,6a+,RP,Red point,sport,\"Ohanavan, West\",,,101,1,,,", lines[2])
        assertEquals(",No date,6a+,RP,Red point,sport,\"Ohanavan, West\",,,103,3,,,", lines[3])
        assertEquals("ends with CRLF", "", lines[4])
        assertEquals(5, lines.size)
    }

    @Test
    fun pitchesColumnListsTheRecordedPitchNumbers() {
        val partial = ascent(4, "2026-10-02", "Long one", null).copy(pitches = listOf(PitchTick(2), PitchTick(1, "onsight")))
        val lines = LogbookCsv.toString(listOf(partial)).split("\r\n")
        assertEquals("2026-10-02,Long one,6a+,RP,Red point,sport,\"Ohanavan, West\",,,104,4,1 2,,", lines[1])
    }

    @Test
    fun qualityColumnCarriesTheRatingLabel() {
        val lines = LogbookCsv.toString(listOf(ascent(5, "2026-10-03", "Gem", null).copy(quality = "megaclassic"))).split("\r\n")
        assertEquals("2026-10-03,Gem,6a+,RP,Red point,sport,\"Ohanavan, West\",,,105,5,,megaclassic,", lines[1])
    }

    @Test
    fun emptyLogbookIsJustTheHeader() {
        assertEquals("date,route,grade,tick,tick_name,gear_style,crag,comment,climbed_with,route_id,ascent_id,pitches,quality,my_grade\r\n", LogbookCsv.toString(emptyList()))
    }
}
