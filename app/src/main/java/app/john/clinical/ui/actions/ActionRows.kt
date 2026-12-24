package app.john.clinical.ui.actions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.ClinicalAction
import app.john.clinical.ui.components.ListDrop
import app.john.clinical.ui.components.OrderButtons

internal fun LazyListScope.actionRows(
    actions: List<ClinicalAction>,
    change: ChangeWorkspace,
    sorting: Boolean,
    open: (String) -> Unit,
    draggedId: String?,
    drop: ListDrop?,
) {
    items(actions.size, key = { actions[it].id }) { index ->
        val action = actions[index]
        Box {
            Surface(
                modifier = Modifier.alpha(if (action.id == draggedId) 0.4f else 1f),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconToggleButton(checked = action.done, onCheckedChange = { checked ->
                        change({ it.editAction(action.id) { target -> target.copy(done = checked) } }, {})
                    }) {
                        Icon(Icons.Default.Check, "Виконано · ${action.title}",
                            tint = if (action.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                    }
                    Column(Modifier.weight(1f).clickable { open(action.id) }.padding(vertical = 8.dp)) {
                        Text(action.title, fontWeight = FontWeight.Medium,
                            textDecoration = if (action.done) TextDecoration.LineThrough else null)
                        if (action.note.isNotBlank()) Text(action.note, style = MaterialTheme.typography.bodySmall)
                    }
                    if (sorting) OrderButtons(action.title, index, actions.size) { step ->
                        change({ it.moveAction(action.id, step) }, {})
                    }
                }
            }
            if (drop?.targetId == action.id) {
                HorizontalDivider(
                    Modifier.align(if (drop.after) Alignment.BottomCenter else Alignment.TopCenter),
                    thickness = 2.dp, color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
