package app.john.clinical.ui.actions

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.ClinicalAction
import app.john.clinical.ui.components.EntryField
import app.john.clinical.ui.components.ReorderableList

@Composable
internal fun ActionsTab(
    journal: app.john.clinical.ui.journal.JournalActions,
    challengeId: String,
    actions: List<ClinicalAction>,
    change: ChangeWorkspace,
    open: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var title by rememberSaveable(challengeId) { mutableStateOf("") }
    var sorting by rememberSaveable(challengeId) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    val byId = remember(actions) { actions.associateBy(ClinicalAction::id) }
    val peers = remember(byId) {
        val ids = byId.keys.toList()
        ids.associateWith { ids }
    }
    val add = {
        val value = title.trim()
        if (value.isNotEmpty()) change({ it.addAction(challengeId, value) }, {
            if (title.trim() == value) title = ""
            focus.clearFocus()
            list.requestScrollToItem(0)
        })
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Виконано · ${actions.count { it.done }}/${actions.size}", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(enabled = sorting || actions.size > 1, onClick = { sorting = !sorting }) {
                Text(if (sorting) "Готово" else "Порядок")
            }
        }
        ReorderableList(
            list, peers,
            canDrag = { _, x, width ->
                val controlsStart = (12.dp + 48.dp).toPx()
                val controlsEnd = (12.dp + if (sorting) 96.dp else 0.dp).toPx()
                x >= controlsStart && x < width - controlsEnd
            },
            reorder = { id, drop -> change({ it.moveActionTo(id, drop.targetId, drop.after) }, {}) },
            modifier = Modifier.weight(1f),
            overlay = { id, overlayModifier ->
                byId[id]?.let { action ->
                    Surface(
                        overlayModifier.padding(horizontal = 12.dp), shape = MaterialTheme.shapes.small,
                        shadowElevation = 6.dp,
                    ) {
                        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                            Text(action.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
        ) { draggedId, drop ->
            LazyColumn(
                Modifier.fillMaxSize(), state = list, userScrollEnabled = draggedId == null,
                contentPadding = PaddingValues(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                actionRows(actions, change, journal, sorting, open, draggedId, drop)
            }
        }
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EntryField(title, { title = it.take(200) }, "Новий захід", Modifier.weight(1f), done = add)
            IconButton(onClick = add, enabled = title.isNotBlank()) {
                Icon(Icons.Default.Add, "Додати захід")
            }
        }
    }
}
