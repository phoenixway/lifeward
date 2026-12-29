package app.john.clinical.ui.journal

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId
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
    JournalEditorHost(data, case.id, change, modifier, copyMarkdown) { openEntry, addEntry ->
        val entries = remember(data.journalEntries, case.id) { data.caseJournal(case.id) }
        var types by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
        var review by rememberSaveable { mutableStateOf(false) }
        var tag by rememberSaveable { mutableStateOf<String?>(null) }
        var hideEvents by rememberSaveable { mutableStateOf(false) }
        var interactive by rememberSaveable(case.id) { mutableStateOf(false) }
        val blocks = rememberInteractive(openEntry)
        val query = if (interactive) blocks.query else ""
        val events = remember(data, case.id) { openEntry.index.subjects.projected(case.id) }
        val projected = if (query.isNotBlank() || hideEvents || review || tag != null || (types.isNotEmpty() && "execution" !in types))
            emptyList() else events
        var observe by rememberSaveable { mutableStateOf(false) }
        var hideReadings by rememberSaveable { mutableStateOf(false) }
        if (observe) ObservationHub(openEntry) { observe = false }
        val readings = remember(data.observations, case.id) {
            data.observations.index.projected[case.id].orEmpty()
        }
        val shown = if (query.isNotBlank() || hideReadings || review || tag != null || (types.isNotEmpty() && JournalSyntax.TEXT_OBSERVATION !in types))
            emptyList() else readings
        val filter = JournalFilter(types.toSet(), review, tag)
        val matches = remember(entries, filter, query) {
            entries.mapNotNull { entry -> entry.matchingBlocks(filter, query)?.let { entry.id to it } }.toMap()
        }
        val visible = remember(matches, entries) { entries.filter { it.id in matches } }
        val zone = ZoneId.systemDefault()
        val timeline by produceState(journalTimeline(emptyList()), visible, projected, shown, zone) {
            value = withContext(Dispatchers.Default) { journalTimeline(visible, projected, shown, zone) }
        }
        var selectedIds by rememberSaveable(case.id) { mutableStateOf(arrayListOf<String>()) }
        val selection = remember(selectedIds) { selectedIds.toSet() }
        val selectedEntries = visible.filter { it.id in selection }
        val activeIds = selectedEntries.mapTo(mutableSetOf(), JournalEntry::id)
        val selecting = activeIds.isNotEmpty()
        var recognize by rememberSaveable(case.id) { mutableStateOf(false) }
        if (recognize) RecognitionPage(openEntry, if (selecting) selectedEntries else visible,
            choosePeriod = !selecting) { recognize = false }
        val leave = { if (interactive && blocks.active) blocks.clear() else if (selecting) selectedIds = arrayListOf() else back() }
        BackHandler(onBack = leave)

        Column(modifier) {
            EditorTopBar(if (selecting) "Вибрано · ${selectedEntries.size}" else "Журнал", leave) {
                if (selecting) TextButton(onClick = { recognize = true }) { Text("Розпізнати", color = Mint) }
                if (!selecting && !blocks.active && (visible.isNotEmpty() || events.isNotEmpty() || readings.isNotEmpty())) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { menu = true }) { Text("Дії ▾", color = Mint) }
                        DropdownMenu(menu, { menu = false }) {
                            if (visible.isNotEmpty()) DropdownMenuItem(text = { Text("Розпізнати спостереження…") },
                                onClick = { menu = false; recognize = true })
                            if (events.isNotEmpty()) DropdownMenuItem(text = {
                                Text(if (hideEvents) "Показати виконання" else "Сховати виконання")
                            }, onClick = { hideEvents = !hideEvents; menu = false })
                            if (readings.isNotEmpty()) DropdownMenuItem(text = {
                                Text(if (hideReadings) "Показати спостереження" else "Сховати спостереження")
                            }, onClick = { hideReadings = !hideReadings; menu = false })
                        }
                    }
                }
                if (selecting) {
                    CopyJournalButton("Копіювати вибрані записи у Markdown") {
                        copyMarkdown(data.exportJournal(selectedEntries))
                    }
                } else if (!blocks.active && entries.isNotEmpty()) {
                    CopyJournalButton("Копіювати журнал у Markdown") { copyMarkdown(data.exportJournal(entries)) }
                }
            }
            openEntry.resume?.let { resume ->
                TextButton(onClick = resume, modifier = Modifier.fillMaxWidth()) { Text("Чернетка відповіді") }
            }
            if (!selecting && entries.isNotEmpty()) JournalFilters(entries, filter, interactive, {
                blocks.clear()
                interactive = !interactive
            }) {
                types = ArrayList(it.types)
                review = it.review
                tag = it.tag
            }
            if (interactive) blocks.Search()
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                if (visible.isEmpty() && projected.isEmpty() && shown.isEmpty()) {
                    item("empty-journal") {
                        Text(
                            if (filter.active) "Немає збігів" else "Поки що немає записів", Modifier.padding(vertical = 16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                journalRows(
                    visible, data.journalTagIcons, data::journalChallengeTitle, openEntry,
                    fragments = matches, interactive = blocks.takeIf { interactive },
                    copy = { copyMarkdown(data.exportJournalEntry(it)) },
                    groups = timeline, stickyDates = true,
                    selectedIds = activeIds,
                    toggleSelection = if (interactive) null else { id ->
                        selectedIds = ArrayList(if (id in activeIds) activeIds - id else activeIds + id)
                    },
                )
            }
            if (interactive) blocks.Controls(matches)
            if (!selecting && !blocks.active) Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { observe = true }, modifier = Modifier.weight(1f)) { Text("Спостереження") }
                FilledTonalButton(
                    onClick = addEntry,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 8.dp),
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
