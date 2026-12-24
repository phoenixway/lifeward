package app.john.clinical.ui.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.ClinicalCase
import app.john.clinical.model.NoteOwner
import app.john.clinical.model.Workspace
import app.john.clinical.ui.components.EditorTopBar

@Composable
internal fun CaseNotesScreen(
    data: Workspace,
    case: ClinicalCase,
    change: ChangeWorkspace,
    back: () -> Unit,
    modifier: Modifier,
) {
    NoteEditorHost(data, NoteOwner(case.id), change, modifier) { notes, openNote ->
        BackHandler(onBack = back)
        Column(modifier) {
            EditorTopBar("Нотатки кейсу", back)
            LazyColumn(
                Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item("case-name") {
                    Text(case.patient, style = MaterialTheme.typography.titleLarge)
                }
                noteRows(notes, openNote)
            }
        }
    }
}
