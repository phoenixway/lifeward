package app.john.clinical.ui.challenge

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.markdown.exportJournalEntry
import app.john.clinical.model.*
import app.john.clinical.ui.journal.journalRows
import app.john.clinical.ui.journal.JournalActions

internal fun LazyListScope.challengeJournalRows(
    data: Workspace,
    challenge: ClinicalChallenge,
    change: ChangeWorkspace,
    copyMarkdown: (String) -> Unit,
    open: JournalActions,
    add: () -> Unit,
) {
    item("challenge-journal-header") {
        Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            HorizontalDivider(Modifier.padding(bottom = 10.dp))
            Text("Журнал кейсу", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = add, contentPadding = PaddingValues(end = 12.dp)) {
                Text("Додати запис до журналу")
            }
        }
    }
    journalRows(
        data.challengeJournal(challenge),
        icons = data.journalTagIcons,
        challengeTitle = { null },
        open = open,
        copy = { copyMarkdown(data.exportJournalEntry(it)) },
        delete = { id -> change({ it.deleteJournalEntry(challenge.caseId, id) }, {}) },
    )
}
