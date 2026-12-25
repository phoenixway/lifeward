package app.john.clinical.ui.journal

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.components.pickDateTime
import app.john.clinical.ui.markdown.MarkdownDocumentEditor
import java.util.UUID

@Composable
internal fun JournalEditorHost(
    data: Workspace,
    caseId: String,
    change: ChangeWorkspace,
    modifier: Modifier,
    challenge: ClinicalChallenge? = null,
    content: @Composable (openEntry: (String) -> Unit, addEntry: () -> Unit) -> Unit,
) {
    var openedId by rememberSaveable(caseId, challenge?.id) { mutableStateOf<String?>(null) }
    val contentState = rememberSaveableStateHolder()
    val id = openedId
    if (id == null) {
        contentState.SaveableStateProvider("journal-parent") {
            content({ openedId = it }, { openedId = UUID.randomUUID().toString() })
        }
        return
    }
    key(id) {
        val entry = data.journalEntries.find { it.id == id && it.caseId == caseId }
        val initialDate = rememberSaveable { entry?.occurredAt ?: System.currentTimeMillis() }
        var occurredAt by rememberSaveable { mutableLongStateOf(initialDate) }
        val context = LocalContext.current
        val close = { if (openedId == id) openedId = null }
        val challengeTitle = if (entry == null) challenge?.title else data.journalChallengeTitle(entry)
        var tags by rememberSaveable { mutableStateOf(ArrayList(entry?.tags.orEmpty())) }
        var icons by remember { mutableStateOf(data.journalTagIcons) }
        val popular = remember(data.journalEntries) {
            data.journalEntries.flatMap { it.allTags() }.groupingBy { it }.eachCount()
                .entries.sortedByDescending { it.value }.map { it.key }
        }
        MarkdownDocumentEditor(
            useSaveIcon = true,
            suggestions = popular,
            editorTitle = if (entry == null) "Новий запис" else "Запис журналу",
            initialTitle = entry?.title.orEmpty(),
            initialMarkdown = entry?.markdown.orEmpty(),
            titleRequired = false,
            deleteLabel = "Видалити запис",
            back = close,
            save = { title, markdown ->
                val saved = entry?.copy(occurredAt = occurredAt, title = title, markdown = markdown)
                    ?: JournalEntry(id, caseId, occurredAt, title, markdown, challenge?.id)
                change({ it.saveJournalEntry(saved.copy(tags = tags)).copy(journalTagIcons = icons) }, close)
            },
            delete = entry?.let { { change({ it.deleteJournalEntry(caseId, id) }, close) } },
            modifier = modifier,
            detailsChanged = occurredAt != initialDate || tags != entry?.tags.orEmpty() || icons != data.journalTagIcons,
            details = {
                TextButton(onClick = { pickDateTime(context, occurredAt, future = false) { occurredAt = it } }) {
                    Text("Час події · ${formatDate(occurredAt)}")
                }
                EntryTags(tags, popular, icons, { tags = ArrayList(it) }, { icons = it })
                if (challengeTitle != null) Text("Виклик · $challengeTitle")
            },
        )
    }
}
