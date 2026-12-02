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
import xyz.intiluha.thecrag.data.logbook.GradeStep
import xyz.intiluha.thecrag.data.logbook.LogbookFilter

/** Keeps the chosen filter over a visit to a route and back, and over a rotation. */
val LogbookFilterSaver: Saver<LogbookFilter, Any> = listSaver(
    save = { listOf(it.sendsOnly, it.minGrade?.grade, it.minGrade?.score, ArrayList(it.styles), ArrayList(it.ticks)) },
    restore = { saved ->
        @Suppress("UNCHECKED_CAST")
        LogbookFilter(
            sendsOnly = saved[0] as Boolean,
            minGrade = (saved[1] as String?)?.let { grade -> (saved[2] as Int?)?.let { GradeStep(grade, it) } },
            styles = (saved[3] as List<String>).toSet(),
            ticks = (saved[4] as List<String>).toSet(),
        )
    },
)

/**
 * The logbook's filters as a row of chips: sends only, a lowest grade, gear styles, tick types.
 * The last three open a menu of what the logbook [ascents] actually hold; a part with nothing to
 * choose between is not shown.
 */
@Composable
fun LogbookFilterBar(ascents: List<Ascent>, filter: LogbookFilter, onChange: (LogbookFilter) -> Unit, modifier: Modifier = Modifier) {
    val grades = remember(ascents) { LogbookFilter.grades(ascents) }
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
        if (grades.isNotEmpty() || filter.minGrade != null) {
            MenuChip(filter.minGrade?.let { stringResource(R.string.filter_grade_from, it.grade) } ?: stringResource(R.string.filter_grade), filter.minGrade != null) { close ->
                DropdownMenuItem(text = { Text(stringResource(R.string.filter_any_grade)) }, onClick = { onChange(filter.copy(minGrade = null)); close() })
                grades.forEach { step ->
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.filter_grade_from, step.grade)) },
                        leadingIcon = { if (step == filter.minGrade) Icon(Icons.Default.Check, null) },
                        onClick = { onChange(filter.copy(minGrade = step)); close() },
                    )
                }
            }
        }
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

/** A chip that opens a menu below itself; [items] gets a function that closes it. */
@Composable
private fun MenuChip(label: String, selected: Boolean, items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected,
            onClick = { open = true },
            label = { Text(label, maxLines = 1) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(FilterChipDefaults.IconSize)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { items { open = false } }
    }
}
