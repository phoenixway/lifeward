package app.john.clinical.ui.notes

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.markdown.MarkdownDocumentEditor

@Composable
internal fun NoteEditorHost(
    data: Workspace,
    owner: NoteOwner,
    change: ChangeWorkspace,
    modifier: Modifier,
    content: @Composable (List<MarkdownNote>, (String) -> Unit) -> Unit,
) {
    var openedId by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    val contentState = rememberSaveableStateHolder()
    val notes = data.notesFor(owner)
    val id = openedId
    if (id == null) {
        contentState.SaveableStateProvider("note-parent") { content(notes) { openedId = it } }
    } else {
        val close = { if (openedId == id) openedId = null }
        key(id) {
            val note = notes.find { it.id == id }
            MarkdownDocumentEditor(
                editorTitle = if (note == null) "Нова нотатка" else "Нотатка",
                initialTitle = note?.title.orEmpty(),
                initialMarkdown = note?.markdown.orEmpty(),
                titleRequired = true,
                deleteLabel = "Видалити нотатку",
                back = close,
                save = { title, markdown ->
                    change({ it.saveNote(MarkdownNote(id, owner, title, markdown)) }, close)
                },
                delete = note?.let { { change({ it.deleteNote(owner, id) }, close) } },
                modifier = modifier,
            )
        }
    }
}
