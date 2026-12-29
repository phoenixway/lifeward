package app.john.clinical.ui.cases

import app.john.clinical.ChangeWorkspace
import app.john.clinical.ui.board.GroupLabel
import app.john.clinical.ui.components.Confirm
import app.john.clinical.ui.components.EntryField
import app.john.clinical.model.*

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun CasesScreen(
    data: Workspace,
    change: ChangeWorkspace,
    export: (ClinicalCase) -> Unit,
    copyText: (String) -> Unit,
    newCase: () -> Unit,
    edit: (ClinicalCase) -> Unit,
    openNotes: (ClinicalCase) -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = app.john.clinical.ui.agendaClock()
    val due = remember(data, now) { data.agenda(now).filter { it.due(now) }.groupingBy { it.caseId }.eachCount() }
    LazyColumn(modifier, contentPadding = PaddingValues(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Кейси", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                app.john.clinical.ui.AgendaButton(data, null, change, copyText)
                Button(onClick = newCase) { Icon(Icons.Default.Add, null); Text("Новий кейс") }
            }
        }
        listOf(false, true).forEach { archived ->
            val cases = data.cases.filter { (it.archivedAt != null) == archived }
            if (!archived || cases.isNotEmpty()) item { GroupLabel(if (archived) "Архів" else "Активні", cases.size) }
            if (!archived && cases.isEmpty()) item { Text("Немає активних кейсів", Modifier.padding(12.dp)) }
            items(cases, key = ClinicalCase::id) { case ->
                val open = {
                    if (archived) edit(case) else change({ it.selectCase(case.id) }, back)
                }
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable(onClick = open).padding(10.dp)) {
                            Text(case.patient, fontWeight = FontWeight.Medium)
                            due[case.id]?.let { Text("Настав час · $it", color = MaterialTheme.colorScheme.error) }
                            case.statusLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            if (case.id == data.activeCaseId) Text("Поточний", style = MaterialTheme.typography.labelMedium)
                        }
                        IconButton(onClick = { openNotes(case) }) {
                            Icon(Icons.AutoMirrored.Filled.List, "Нотатки кейсу · ${case.patient}")
                        }
                        TextButton(onClick = { export(case) }) { Text("Експорт") }
                        if (archived) {
                            IconButton(onClick = { change({ it.restoreCase(case.id) }, back) }) {
                                Icon(Icons.Default.Refresh, "Відновити · ${case.patient}")
                            }
                        } else {
                            IconButton(onClick = { edit(case) }) { Icon(Icons.Default.Edit, "Редагувати · ${case.patient}") }
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun CaseEditor(
    case: ClinicalCase?,
    dismiss: () -> Unit,
    save: (String, String) -> Unit,
    archive: () -> Unit,
) {
    var patient by rememberSaveable(case?.id) { mutableStateOf(case?.patient.orEmpty()) }
    var notes by rememberSaveable(case?.id) { mutableStateOf(case?.notes.orEmpty()) }
    var confirmArchive by rememberSaveable(case?.id) { mutableStateOf(false) }
    if (confirmArchive) {
        Confirm("Архівувати кейс?", "Кейс і його виклики можна відновити з архіву.", "Архівувати",
            { confirmArchive = false }, archive)
    } else {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(if (case == null) "Новий кейс" else "Редагувати кейс") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EntryField(patient, { patient = it.take(160) }, "Назва пацієнта", Modifier.fillMaxWidth())
                    EntryField(notes, { notes = it }, "Базові відомості", Modifier.fillMaxWidth(), singleLine = false, minLines = 2)
                    if (case != null && case.archivedAt == null) {
                        TextButton(onClick = { confirmArchive = true }) { Text("Архівувати кейс") }
                    }
                }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("Скасувати") } },
            confirmButton = {
                TextButton(enabled = patient.isNotBlank(), onClick = { save(patient, notes) }) {
                    Text(if (case == null) "Створити" else "Зберегти")
                }
            },
        )
    }
}
