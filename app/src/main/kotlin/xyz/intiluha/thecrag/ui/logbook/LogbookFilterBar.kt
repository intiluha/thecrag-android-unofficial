package xyz.intiluha.thecrag.ui.logbook

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.intiluha.thecrag.R
import xyz.intiluha.thecrag.data.logbook.Ascent
import xyz.intiluha.thecrag.domain.GradeSystem
import xyz.intiluha.thecrag.ui.common.GradeRangeChips
import xyz.intiluha.thecrag.ui.common.MenuChip
import xyz.intiluha.thecrag.ui.common.restoreGradeRange
import xyz.intiluha.thecrag.ui.common.saved
import xyz.intiluha.thecrag.data.logbook.LogbookFilter

/** Keeps the chosen filter over a visit to a route and back, and over a rotation. */
val LogbookFilterSaver: Saver<LogbookFilter, Any> = listSaver(
    save = { listOf(it.sendsOnly, ArrayList(it.styles), ArrayList(it.ticks)) + it.grades.saved() },
    restore = { saved ->
        @Suppress("UNCHECKED_CAST")
        LogbookFilter(
            sendsOnly = saved[0] as Boolean,
            grades = restoreGradeRange(saved, 3),
            styles = (saved[1] as List<String>).toSet(),
            ticks = (saved[2] as List<String>).toSet(),
        )
    },
)

/**
 * The logbook's filters as a row of chips: sends only, a grade range, gear styles, tick types.
 * The grade chips offer the grades of the preferred [system] that the logbook's routes span; the last two
 * open a menu of what the logbook [ascents] actually hold. A part with nothing to choose between is not shown.
 */
@Composable
fun LogbookFilterBar(ascents: List<Ascent>, system: GradeSystem, filter: LogbookFilter, onChange: (LogbookFilter) -> Unit, modifier: Modifier = Modifier) {
    val grades = remember(ascents, system) { system.spanning(LogbookFilter.scores(ascents)) }
    val styles = remember(ascents) { LogbookFilter.styles(ascents) }
    val ticks = remember(ascents, filter.sendsOnly) { LogbookFilter.ticks(ascents, filter.sendsOnly) }
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = filter.sendsOnly,
            onClick = { onChange(filter.withSendsOnly(!filter.sendsOnly)) },
            label = { Text(stringResource(R.string.filter_sends)) },
            leadingIcon = if (filter.sendsOnly) ({ Icon(Icons.Default.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }) else null,
        )
        if (grades.isNotEmpty() || filter.grades.active) GradeRangeChips(grades, filter.grades) { onChange(filter.copy(grades = it)) }
        if (styles.size > 1 || filter.styles.isNotEmpty()) {
            val chosen = styles.filter { it in filter.styles }.joinToString(", ", transform = LogbookFilter::styleName)
            MenuChip(chosen.ifEmpty { stringResource(R.string.filter_style) }, filter.styles.isNotEmpty()) {
                styles.forEach { style ->
                    DropdownMenuItem(
                        text = { Text(LogbookFilter.styleName(style)) },
                        leadingIcon = { if (style in filter.styles) Icon(Icons.Default.Check, null) },
                        onClick = { onChange(filter.toggleStyle(style)) },
                    )
                }
            }
        }
        if (ticks.size > 1 || filter.ticks.isNotEmpty()) {
            val chosen = ticks.filter { it.first in filter.ticks }.joinToString(", ") { it.second }
            MenuChip(chosen.ifEmpty { stringResource(R.string.filter_tick) }, filter.ticks.isNotEmpty()) {
                ticks.forEach { (label, name) ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        leadingIcon = { if (label in filter.ticks) Icon(Icons.Default.Check, null) },
                        onClick = { onChange(filter.toggleTick(label)) },
                    )
                }
            }
        }
    }
}
