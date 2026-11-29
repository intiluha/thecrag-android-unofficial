package xyz.intiluha.thecrag.ui.route

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.intiluha.thecrag.R
import xyz.intiluha.thecrag.data.repo.RouteFactsEditor
import xyz.intiluha.thecrag.domain.RouteDetail
import xyz.intiluha.thecrag.ui.common.describe

/**
 * Asks for what theCrag lacks about [route] ([missing]: bolt count, length) right after an ascent
 * was logged. Either field may stay empty; Save sends what was filled in to theCrag's guide, where
 * everyone sees it, and [onSaved] follows. A refusal stays in the dialog as text.
 */
@Composable
fun RouteFactsDialog(route: RouteDetail, missing: RouteFactsEditor.Missing, editor: RouteFactsEditor, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var bolts by remember { mutableStateOf("") }
    var height by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val boltCount = bolts.toIntOrNull()?.takeIf { it > 0 }
    val heightText = RouteFactsEditor.heightText(height)
    val boltsOk = bolts.isBlank() || boltCount != null
    val heightOk = height.isBlank() || heightText != null
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.route_facts_title)) },
        text = {
            Column {
                Text(stringResource(R.string.route_facts_text, route.name), style = MaterialTheme.typography.bodyMedium)
                if (missing.bolts) {
                    OutlinedTextField(
                        bolts, { bolts = it.filter(Char::isDigit).take(3) }, label = { Text(stringResource(R.string.route_facts_bolts)) }, singleLine = true,
                        isError = !boltsOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                if (missing.height) {
                    OutlinedTextField(
                        height, { height = it.take(8) }, label = { Text(stringResource(R.string.route_facts_height)) }, singleLine = true,
                        isError = !heightOk, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                error?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && boltsOk && heightOk && (boltCount != null || heightText != null),
                onClick = {
                    scope.launch {
                        busy = true
                        try {
                            editor.save(route.id, boltCount, heightText)
                            onSaved()
                        } catch (e: Exception) {
                            error = e.describe()
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.not_now)) } },
    )
}
