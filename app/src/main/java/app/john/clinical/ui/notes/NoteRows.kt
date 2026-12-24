package app.john.clinical.ui.notes

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.john.clinical.model.MarkdownNote
import java.util.UUID

internal fun LazyListScope.noteRows(notes: List<MarkdownNote>, open: (String) -> Unit) {
    item("notes-header") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Нотатки", Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = { open(UUID.randomUUID().toString()) }) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Додати нотатку")
            }
        }
    }
    if (notes.isEmpty()) {
        item("notes-empty") {
            Text("Поки що немає нотаток", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    items(notes, key = { "note-${it.id}" }) { note ->
        Surface(onClick = { open(note.id) }, shape = MaterialTheme.shapes.small) {
            Text(
                note.title, Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(12.dp),
                style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
