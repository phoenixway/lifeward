package app.john.clinical.ui.board

import app.john.clinical.ChangeWorkspace
import app.john.clinical.ui.components.Confirm
import app.john.clinical.model.*

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
private fun CaseStatusMenu(case: ClinicalCase, change: ChangeWorkspace) {
    var expanded by remember(case.id) { mutableStateOf(false) }
    var confirmArchive by rememberSaveable(case.id) { mutableStateOf(false) }
    if (confirmArchive) {
        Confirm("Архівувати кейс?", "Кейс і його виклики можна відновити з архіву.", "Архівувати",
            { confirmArchive = false }) {
            confirmArchive = false
            change({ it.archiveCase(case.id) }, {})
        }
    }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(case.statusLabel?.let { "Статус кейсу: $it" } ?: "Статус не вибрано")
            Icon(Icons.Default.ArrowDropDown, "Змінити статус кейсу")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            CaseStatus.entries.forEach { status ->
                DropdownMenuItem(
                    text = { Text(status.label) },
                    onClick = {
                        expanded = false
                        change({ it.updateCaseStatus(case.id, status) }, {})
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(ClinicalCase.ARCHIVED_LABEL) },
                onClick = {
                    expanded = false
                    confirmArchive = true
                },
            )
        }
    }
}

@Composable
internal fun BoardScreen(
    data: Workspace,
    case: ClinicalCase,
    change: ChangeWorkspace,
    copyText: (String) -> Unit,
    open: (ClinicalChallenge) -> Unit,
    close: () -> Unit,
    edit: () -> Unit,
    export: () -> Unit,
    openNotes: () -> Unit,
    openJournal: () -> Unit,
    openSituation: () -> Unit,
    addEntry: () -> Unit,
    observe: () -> Unit,
    trends: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var filter by rememberSaveable { mutableStateOf<Horizon?>(null) }
    var showDeferred by rememberSaveable { mutableStateOf(false) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    var horizon by rememberSaveable { mutableStateOf(Horizon.HOUR) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(data.challenges, case.id) {
        while (true) {
            now = System.currentTimeMillis()
            val next = data.caseChallenges(case.id).asSequence()
                .filter { it.status != Status.DONE }
                .flatMap { sequenceOf(it.reviewAt, it.deferredUntil).filterNotNull() }
                .filter { it > now }.minOrNull()
            if (next == null) break
            delay((next - now).coerceIn(1, 60_000))
        }
    }
    val groups = data.boardGroups(case.id, now, filter)
    val firstActions = remember(data.actions) {
        data.actions.filter { !it.done && it.cancelledAt == null }.groupBy(ClinicalAction::challengeId)
            .mapValues { (_, actions) -> actions.minBy(ClinicalAction::priorityOrder) }
    }
    val count = groups.immediate.size + groups.horizons.values.sumOf { it.size }
    val add = {
        val submitted = title.trim()
        if (submitted.isNotBlank()) {
            val selected = horizon
            val submittedFilter = filter
            change({ it.addChallenge(case.id, submitted, selected) }, {
                if (title.trim() == submitted) title = ""
                if (filter != null && filter == submittedFilter) filter = selected
            })
        }
    }
    Column(modifier) {
        CaseTopBar(case.patient, close, edit, export, openNotes, openJournal, openSituation, addEntry, observe, trends)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CaseStatusMenu(case, change) }
            app.john.clinical.ui.ContextButton(data, case, change, copyText, openJournal, openSituation, trends)
            app.john.clinical.ui.AgendaButton(data, case.id, change, copyText)
        }
        HorizonFilter(filter) {
            filter = it
            if (it != null) horizon = it
        }
        key(filter) {
            val list = rememberLazyListState()
            ReorderableChallengeList(
                list, groups,
                reorder = { id, drop -> change({ it.moveChallengeTo(id, drop.targetId, drop.after) }, {}) },
                modifier = Modifier.weight(1f),
            ) { draggedId, drop ->
                LazyColumn(
                    Modifier.fillMaxSize(), state = list, userScrollEnabled = draggedId == null,
                    contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 8.dp),
                ) {
                    if (groups.immediate.isNotEmpty()) {
                        item("immediate") { GroupLabel("Негайно", groups.immediate.size, urgent = true) }
                        challengeRows(groups.immediate, firstActions, now, open, change, filter == null, draggedId, drop)
                    }
                    for ((group, items) in groups.horizons) {
                        if (filter == null) item(group.name) { GroupLabel(group.label, items.size) }
                        challengeRows(items, firstActions, now, open, change, false, draggedId, drop)
                    }
                    if (count == 0) item("empty") {
                        Text("Немає актуальних викликів", Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (groups.deferred.isNotEmpty()) {
                        item("deferred") {
                            FoldLabel("Відкладені", groups.deferred.size, showDeferred) { showDeferred = !showDeferred }
                        }
                        if (showDeferred) challengeRows(groups.deferred, firstActions, now, open, change, filter == null)
                    }
                    if (groups.done.isNotEmpty()) {
                        item("done") { FoldLabel("Виконані", groups.done.size, showDone) { showDone = !showDone } }
                        if (showDone) challengeRows(groups.done, firstActions, now, open, change, filter == null)
                    }
                }
            }
        }
        ChallengeComposer(title, { title = it.take(200) }, horizon, { horizon = it }, add)
    }
}

@Composable
internal fun GroupLabel(label: String, size: Int, urgent: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(top = 6.dp), shape = MaterialTheme.shapes.extraSmall,
        color = if (urgent) colors.errorContainer else colors.surfaceVariant,
        contentColor = if (urgent) colors.onErrorContainer else colors.onSurfaceVariant,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(size.toString(), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun FoldLabel(label: String, size: Int, expanded: Boolean, toggle: () -> Unit) {
    TextButton(onClick = toggle, modifier = Modifier.fillMaxWidth().semantics {
        stateDescription = if (expanded) "Розгорнуто" else "Згорнуто"
    }) {
        Text(label, Modifier.weight(1f))
        Text(size.toString())
        Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
    }
}
