package app.john.clinical.ui.challenge

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import app.john.clinical.ui.markdown.MarkdownInput
import app.john.clinical.ui.markdown.MarkdownPreview

@Composable
internal fun ChallengeMarkdown(
    label: String,
    body: String,
    preview: Boolean,
    togglePreview: () -> Unit,
    edit: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("$label · Markdown", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = {
                focus.clearFocus()
                keyboard?.hide()
                togglePreview()
            }) { Text(if (preview) "Редагувати" else "Перегляд") }
        }
        if (preview) {
            Surface(shape = MaterialTheme.shapes.small) {
                MarkdownPreview(body.ifBlank { "$label порожня" }, Modifier.fillMaxWidth().padding(12.dp))
            }
        } else {
            MarkdownInput(body, edit, Modifier.fillMaxWidth())
        }
    }
}
