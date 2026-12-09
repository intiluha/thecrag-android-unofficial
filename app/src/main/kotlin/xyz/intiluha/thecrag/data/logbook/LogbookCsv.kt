package xyz.intiluha.thecrag.data.logbook

/**
 * The downloaded logbook as RFC 4180 CSV (comma separated, quotes doubled,
 * CRLF line ends, UTF-8 with no BOM). One row per ascent, newest first, the
 * same fields the app stores; nothing is fetched for this. `pitches` lists the
 * pitch numbers the ascent records, space separated (`1`, `1 2 3`), and is
 * empty for an ascent without pitch details, i.e. of the whole route. `quality`
 * is the climber's rating as theCrag labels it (`crap` … `megaclassic`), empty
 * when the ascent has none. `grade` is the route's; `my_grade` is the one the climber
 * suggested with the ascent (or, failing that, the ascent's grade override), when there is one.
 */
object LogbookCsv {
    val HEADER = listOf("date", "route", "grade", "tick", "tick_name", "gear_style", "crag", "comment", "climbed_with", "route_id", "ascent_id", "pitches", "quality", "my_grade")

    fun write(ascents: List<Ascent>, out: Appendable) {
        out.row(HEADER)
        ascents.sortedWith(compareByDescending<Ascent> { it.date ?: "" }.thenByDescending { it.id }).forEach { a ->
            out.row(
                listOf(
                    a.date, a.routeName, a.grade, a.tick, a.tickName, a.gearStyle, a.cragName, a.comment, a.partners,
                    a.routeId?.toString(), a.id.toString(), a.pitchNumbers.sorted().joinToString(" "), a.quality, a.myGrade,
                ),
            )
        }
    }

    fun toString(ascents: List<Ascent>): String = StringBuilder().also { write(ascents, it) }.toString()

    /** File name for a save dialog, e.g. `thecrag-logbook-2026-10-25.csv`. */
    fun fileName(date: String): String = "thecrag-logbook-$date.csv"

    private fun Appendable.row(cells: List<String?>) {
        cells.forEachIndexed { i, c ->
            if (i > 0) append(',')
            append(quote(c ?: ""))
        }
        append("\r\n")
    }

    private fun quote(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
