package app.john.clinical.ui.journal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.markdown.exportJournal
import app.john.clinical.markdown.exportJournalEntry
import app.john.clinical.model.*
import app.john.clinical.ui.Mint
import app.john.clinical.ui.components.EditorTopBar

@Composable
internal fun JournalScreen(
    data: Workspace,
    case: ClinicalCase,
    change: ChangeWorkspace,
    back: () -> Unit,
    copyMarkdown: (String) -> Unit,
    modifier: Modifier,
) {
    JournalEditorHost(data, case.id, change, modifier) { openEntry, addEntry ->
        val entries = data.caseJournal(case.id)
        var selectedIds by rememberSaveable(case.id) { mutableStateOf(arrayListOf<String>()) }
        val selection = remember(selectedIds) { selectedIds.toSet() }
        val selectedEntries = entries.filter { it.id in selection }
        val activeIds = selectedEntries.mapTo(mutableSetOf(), JournalEntry::id)
        val selecting = activeIds.isNotEmpty()
        val leave = { if (selecting) selectedIds = arrayListOf() else back() }
        BackHandler(onBack = leave)

        Column(modifier) {
            EditorTopBar(if (selecting) "Вибрано · ${selectedEntries.size}" else "Журнал", leave) {
                if (selecting) {
                    CopyJournalButton("Копіювати вибрані записи у Markdown") {
                        copyMarkdown(data.exportJournal(selectedEntries))
                    }
                } else if (entries.isNotEmpty()) {
                    CopyJournalButton("Копіювати журнал у Markdown") { copyMarkdown(data.exportJournal(entries)) }
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                if (entries.isEmpty()) {
                    item("empty-journal") {
                        Text(
                            "Поки що немає записів", Modifier.padding(vertical = 16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                journalRows(
                    entries, data.journalTagIcons, data::journalChallengeTitle, openEntry,
                    copy = { copyMarkdown(data.exportJournalEntry(it)) },
                    delete = { id -> change({ it.deleteJournalEntry(case.id, id) }, {}) },
                    stickyDates = true,
                    selectedIds = activeIds,
                    toggleSelection = { id ->
                        selectedIds = ArrayList(if (id in activeIds) activeIds - id else activeIds + id)
                    },
                )
            }
            if (!selecting) {
                FilledTonalButton(
                    onClick = addEntry,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Новий запис")
                }
            }
        }
    }
}

@Composable
private fun CopyJournalButton(label: String, copy: () -> Unit) {
    IconButton(onClick = copy, modifier = Modifier.semantics { contentDescription = label }) {
        Canvas(Modifier.size(22.dp)) {
            val stroke = 1.6.dp.toPx()
            val corner = CornerRadius(2.dp.toPx())
            val left = 3.dp.toPx()
            val top = 7.dp.toPx()
            val side = 11.dp.toPx()
            drawRoundRect(Mint, Offset(left, top), Size(side, side), corner, style = Stroke(stroke))
            val right = 19.dp.toPx()
            val upper = 3.dp.toPx()
            drawLine(Mint, Offset(8.dp.toPx(), upper), Offset(right, upper), stroke)
            drawLine(Mint, Offset(right, upper), Offset(right, 14.dp.toPx()), stroke)
        }
    }
}
