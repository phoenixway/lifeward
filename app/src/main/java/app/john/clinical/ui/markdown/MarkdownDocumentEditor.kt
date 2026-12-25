package app.john.clinical.ui.markdown

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import app.john.clinical.ui.Mint
import app.john.clinical.ui.components.Confirm
import app.john.clinical.ui.components.EditorTopBar
import app.john.clinical.ui.components.EntryField

@Composable
internal fun MarkdownDocumentEditor(
    editorTitle: String,
    initialTitle: String,
    initialMarkdown: String,
    titleRequired: Boolean,
    deleteLabel: String,
    back: () -> Unit,
    save: (String, String) -> Unit,
    delete: (() -> Unit)?,
    modifier: Modifier,
    useSaveIcon: Boolean = false,
    bodyOnly: Boolean = false,
    suggestions: List<String>? = null,
    detailsChanged: Boolean = false,
    details: @Composable (() -> Unit)? = null,
) {
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var markdown by rememberSaveable { mutableStateOf(initialMarkdown) }
    var preview by rememberSaveable { mutableStateOf(bodyOnly && initialMarkdown.isNotBlank()) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val changed = title != initialTitle || markdown != initialMarkdown || detailsChanged
    val canSave = changed && (bodyOnly || if (titleRequired) title.isNotBlank() else markdown.isNotBlank())
    val goBack = { if (changed) discard = true else back() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = goBack)

    if (discard) {
        Confirm("Вийти без збереження?", "Зміни буде втрачено.", "Вийти", { discard = false }, back)
    }
    if (deleting && delete != null) {
        Confirm("$deleteLabel?", "Текст буде видалено.", "Видалити", { deleting = false }) {
            deleting = false
            delete()
        }
    }
    val typing = !preview && WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    var formatting by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        EditorTopBar(editorTitle, goBack) {
            if (!useSaveIcon) TextButton(onClick = { save(title, markdown) }, enabled = canSave) {
                Text("Зберегти", color = if (canSave) Mint else Mint.copy(alpha = 0.45f))
            }
            if (typing) {
                TextButton(onClick = { formatting = !formatting }) {
                    Text(if (formatting) "Сховати" else "Aa", color = Mint)
                }
            } else if (delete != null) {
                IconButton(onClick = { deleting = true }) {
                    Icon(Icons.Default.Delete, deleteLabel, tint = Mint)
                }
            }
            if (useSaveIcon) {
                IconButton(
                    onClick = { save(title, markdown) },
                    enabled = canSave,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = Mint,
                        disabledContentColor = Mint.copy(alpha = 0.45f),
                    ),
                ) {
                    Icon(Icons.Default.Check, "Зберегти")
                }
            }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = if (typing) 0.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!typing && !bodyOnly) {
                details?.invoke()
                EntryField(title, { title = it }, if (titleRequired) "Назва" else "Назва (необовʼязково)", Modifier.fillMaxWidth())
            }
            if (!typing) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Markdown", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = {
                    focus.clearFocus()
                    keyboard?.hide()
                    preview = !preview
                }) { Text(if (preview) "Редагувати" else "Перегляд") }
            }
            if (preview) {
                Surface(Modifier.fillMaxWidth().weight(1f), shape = MaterialTheme.shapes.small) {
                    MarkdownPreview(
                        markdown.ifBlank { "Текст порожній" },
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                        highlightTags = suggestions != null,
                    )
                }
            } else {
                MarkdownInput(markdown, { markdown = it }, Modifier.fillMaxWidth().weight(1f), fillHeight = true, suggestions = suggestions,
                    showToolbar = !typing || formatting)
            }
        }
    }
}
