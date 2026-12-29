package app.john.clinical.ui.actions

import app.john.clinical.ui.journal.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.Mint
import app.john.clinical.ui.components.Confirm
import app.john.clinical.ui.components.EditorTopBar
import app.john.clinical.ui.components.EntryField
import app.john.clinical.ui.notes.NoteEditorHost
import app.john.clinical.ui.notes.noteRows

@Composable
internal fun ActionScreen(
    data: Workspace,
    challenge: ClinicalChallenge,
    action: ClinicalAction,
    change: ChangeWorkspace,
    back: () -> Unit,
    modifier: Modifier,
    journal: JournalActions,
) {
    NoteEditorHost(data, NoteOwner(challenge.caseId, challenge.id, action.id), change, modifier) { notes, openNote ->
        var register by rememberSaveable { mutableStateOf(false) }
        if (register) RegisterExecution(journal, action, emptyList()) { register = false }
        var title by rememberSaveable { mutableStateOf(action.title) }
        var note by rememberSaveable { mutableStateOf(action.note) }
        var discard by rememberSaveable { mutableStateOf(false) }
        var deleting by rememberSaveable { mutableStateOf(false) }
        val changed = title != action.title || note != action.note
        val goBack = { if (changed) discard = true else back() }
        BackHandler(onBack = goBack)
        if (discard) {
            Confirm("Вийти без збереження?", "Зміни заходу буде втрачено.", "Вийти", { discard = false }, back)
        }
        if (deleting) {
            Confirm("Видалити захід?", "Захід, нотатки, виконання, очікування, оцінки та зв’язки буде видалено. Записи журналу залишаться.", "Видалити", { deleting = false }) {
                change({ it.deleteAction(action.id) }, back)
            }
        }
        Column(modifier) {
            EditorTopBar("Захід", goBack) {
                if (changed) {
                    TextButton(enabled = title.isNotBlank(), onClick = {
                        val savedTitle = title.trim()
                        val savedNote = note.trim()
                        change({ it.editAction(action.id) { current ->
                            current.copy(title = savedTitle, note = savedNote)
                        } }, back)
                    }) { Text("Зберегти", color = if (title.isNotBlank()) Mint else Mint.copy(alpha = 0.45f)) }
                }
            }
            LazyColumn(
                Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item("action-fields") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (action.cancelledAt != null) Text("План скасовано · " +
                            app.john.clinical.ui.components.formatDate(action.cancelledAt))
                        EffectButton(journal, action.id)
                        RelatedMaterials(journal, action.subject(challenge.caseId))
                        Row {
                            if (!action.done && action.cancelledAt == null) TextButton(onClick = { register = true }) { Text("Виконати") }
                            else TextButton(onClick = { journal.submit({}) { it.reopen(action) } }) { Text("Відкрити знову") }
                            TextButton(onClick = { journal.fromBoard(action, null) }) { Text("+ Запис журналу") }
                        }
                        val last = journal.index.subjects.byAction[action.id]?.lastOrNull()
                        if (last != null) SubjectButton(journal, last.subject)
                        else if (action.done) Text("Виконано · час невідомий")
                        EntryField(title, { title = it }, "Текст заходу", Modifier.fillMaxWidth(),
                            singleLine = false, minLines = 4, maxLines = 10)
                        EntryField(note, { note = it }, "Примітка", Modifier.fillMaxWidth(),
                            singleLine = false, minLines = 2, maxLines = 4)
                        HorizontalDivider()
                    }
                }
                noteRows(notes, openNote)
                if (!action.done && action.cancelledAt == null) item("cancel-action") {
                    TextButton(onClick = { journal.submit({}) { it.cancelPlan(action) } }) { Text("Скасувати запланований захід") }
                }
                item("delete-action") {
                    TextButton(onClick = { deleting = true }) {
                        Text("Видалити захід", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
