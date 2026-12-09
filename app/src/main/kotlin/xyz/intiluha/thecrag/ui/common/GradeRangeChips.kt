package xyz.intiluha.thecrag.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import xyz.intiluha.thecrag.R
import xyz.intiluha.thecrag.domain.GradeRange
import xyz.intiluha.thecrag.domain.GradeStep

/** A chip that opens a menu below itself; [items] gets a function that closes it. */
@Composable
fun MenuChip(label: String, selected: Boolean, items: @Composable (close: () -> Unit) -> Unit) {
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

/**
 * The two ends of a grade [range] as chips for the caller's row: "From" and "Up to", each opening a menu of
 * [steps], the grades of the climber's preferred system that the list at hand spans, easiest first.
 */
@Composable
fun GradeRangeChips(steps: List<GradeStep>, range: GradeRange, onChange: (GradeRange) -> Unit) {
    MenuChip(range.from?.let { stringResource(R.string.filter_grade_from, it.grade) } ?: stringResource(R.string.grade_from), range.from != null) { close ->
        DropdownMenuItem(text = { Text(stringResource(R.string.filter_any_grade)) }, onClick = { onChange(range.withFrom(null)); close() })
        steps.forEach { step ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.filter_grade_from, step.grade)) },
                leadingIcon = { if (step == range.from) Icon(Icons.Default.Check, null) },
                onClick = { onChange(range.withFrom(step)); close() },
            )
        }
    }
    MenuChip(range.to?.let { stringResource(R.string.filter_grade_to, it.grade) } ?: stringResource(R.string.grade_to), range.to != null) { close ->
        DropdownMenuItem(text = { Text(stringResource(R.string.filter_any_grade)) }, onClick = { onChange(range.withTo(null)); close() })
        steps.forEach { step ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.filter_grade_to, step.grade)) },
                leadingIcon = { if (step == range.to) Icon(Icons.Default.Check, null) },
                onClick = { onChange(range.withTo(step)); close() },
            )
        }
    }
}

/** A grade range as plain values for a saver: both ends' text and bounds. */
fun GradeRange.saved(): List<Any?> = listOf(from?.grade, from?.lo, from?.hi, to?.grade, to?.lo, to?.hi)

/** The range [saved] wrote, read back from [at] on. */
fun restoreGradeRange(saved: List<Any?>, at: Int = 0): GradeRange {
    fun step(i: Int) = (saved[i] as String?)?.let { GradeStep(it, saved[i + 1] as Int, saved[i + 2] as Int) }
    return GradeRange(step(at), step(at + 3))
}

/** Keeps the chosen grade range over a visit to a route and back, and over a rotation. */
val GradeRangeSaver: Saver<GradeRange, Any> = listSaver(save = { it.saved() }, restore = { restoreGradeRange(it) })
