package app.john.clinical.ui.challenge

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.model.Subject
import app.john.clinical.model.body
import app.john.clinical.ui.journal.DocumentAccess
import app.john.clinical.ui.journal.JournalActions
import app.john.clinical.ui.markdown.MarkdownPreview

@Composable
internal fun ChallengeMarkdown(actions: JournalActions, subject: Subject) {
    val body = actions.index.data.body(subject)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        DocumentAccess(actions, subject)
        Surface(shape = MaterialTheme.shapes.small) {
            MarkdownPreview(body.ifBlank { "Текст порожній" }, Modifier.fillMaxWidth().padding(12.dp))
        }
    }
}
