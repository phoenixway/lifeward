package app.john.clinical.ui.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.components.pickDateTime
import app.john.clinical.ui.board.ChallengeComposer

@Composable
internal fun SourceList(actions: JournalActions, sources: List<BlockSnapshot>, insert: ((String) -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    var original by remember { mutableStateOf<BlockSnapshot?>(null) }
    if (sources.isEmpty()) return
    TextButton(onClick = { open = !open }) {
        Text("Джерела · ${sources.size}  " + if (open) "▴" else "▾ " + sources.first().content, maxLines = 1)
    }
    if (open) Column(Modifier.heightIn(max = 158.dp).verticalScroll(rememberScrollState()).padding(8.dp)) {
        for (q in sources) {
            SnapshotText(actions.index, q)
            Row {
                if (actions.index.current(q.caseId, q.ref) != null) {
                    TextButton(onClick = { original = q }) { Text("Відкрити запис") }
                }
                if (insert != null) TextButton(onClick = { insert(q.content) }) { Text("Вставити") }
            }
        }
    }
    original?.let { OriginalBlock(actions.index, it) { original = null } }
}

@Composable
internal fun UseBlocks(actions: JournalActions, sources: List<BlockSnapshot>, close: () -> Unit) {
    var operation by rememberSaveable { mutableStateOf<DomainUse?>(null) }
    var chosen by remember { mutableStateOf<Subject?>(null) }
    val index = actions.index.subjects
    val case = index.cases.getValue(actions.caseId)
    val op = operation
    if (op == null) {
        val recommended = Continuations.recommended(sources.map { it.type })
        AlertDialog(onDismissRequest = close, title = { Text("Використати · ${case.patient}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (item in (recommended + DomainUse.entries).distinct()) {
                        Text(item.label, Modifier.fillMaxWidth().clickable { operation = item }.padding(vertical = 12.dp),
                            color = if (item in recommended) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                        if (item == recommended.last()) HorizontalDivider()
                    }
                }
            }, confirmButton = { TextButton(onClick = close) { Text("Скасувати") } })
        return
    }
    if (op == DomainUse.OBSERVE) {
        ObservationHub(actions, sources, close = close)
        return
    }
    if (op == DomainUse.CHALLENGE) {
        var title by rememberSaveable { mutableStateOf(sources.singleOrNull()?.content?.trim()
            ?.takeIf { it.length <= 100 && '\n' !in it && '\r' !in it }.orEmpty()) }
        var horizon by rememberSaveable { mutableStateOf(Horizon.HOUR) }
        JournalPage("Новий виклик · ${case.patient}", close) {
            SourceList(actions, sources)
            ChallengeComposer(title, { title = it.take(200) }, horizon, { horizon = it }) {
                if (title.isNotBlank()) actions.submit(close) { it.createChallenge(case.id, title, horizon, sources) }
            }
        }
        return
    }
    val subject = chosen
    if (subject == null) {
        TargetPicker(actions, op, sources, { operation = null }) { chosen = it }
        return
    }
    val owner = index.challenge(subject)
    val event = index.events[subject.id]
    val action = index.actions[subject.id]
    val back = { chosen = null }
    when (op) {
        DomainUse.MODEL, DomainUse.STRATEGY -> DocumentEditor(actions, subject, sources, close)
        DomainUse.ACTION -> if (owner != null) NewAction(actions, sources, owner, close)
        DomainUse.EXECUTE -> if (action != null) RegisterExecution(actions, action, sources, close)
        else -> {
            val relation = when (op) {
                DomainUse.RESULT -> Relation.OUTCOME
                DomainUse.EVIDENCE -> Relation.EXECUTION
                else -> Relation.RELATED
            }
            AlertDialog(onDismissRequest = back, title = { Text(op.label) }, text = {
                Column {
                    Text(case.patient + " · " + targetLabel(index, subject))
                    SourceList(actions, sources)
                    if (event != null) Text("Зареєстровано · " + formatDate(event.recordedAt))
                }
            }, confirmButton = {
                TextButton(onClick = { actions.submit(close) { it.attach(subject, sources, relation) } }) { Text("Пов’язати") }
            }, dismissButton = { TextButton(onClick = back) { Text("Назад") } })
        }
    }
}

// Scope a confirmation to the exact workspace shown to the user. Queued second taps cannot replay it.
internal fun JournalActions.submit(close: () -> Unit, operation: (Workspace) -> Workspace) {
    change({ current ->
        require(current == index.data)
        operation(current)
    }, close)
}

private fun targetLabel(index: DomainIndex, s: Subject): String {
    val title = index.label(s).orEmpty()
    val parent = index.challenge(s)?.title.orEmpty()
    return when (s.kind) {
        SubjectKind.EXECUTION -> {
            val event = index.events.getValue(s.id)
            val time = event.occurredAt?.let { formatDate(it) } ?: "Час невідомий · запис " + formatDate(event.recordedAt)
            "$time · $parent · $title"
        }
        SubjectKind.ACTION -> "$parent · $title" + when {
            index.actions[s.id]?.done == true -> " · Виконано"
            index.actions[s.id]?.cancelledAt != null -> " · Скасовано"
            else -> ""
        }
        else -> s.kind.label + " · " + title
    }
}

@Composable
private fun TargetPicker(actions: JournalActions, op: DomainUse, sources: List<BlockSnapshot>,
    close: () -> Unit, choose: (Subject) -> Unit) {
    val index = actions.index.subjects
    val case = index.cases.getValue(actions.caseId)
    var query by rememberSaveable { mutableStateOf("") }
    var all by rememberSaveable { mutableStateOf(false) }
    val suggestion = sources.flatMap { q ->
        listOfNotNull(actions.index.entries[q.ref.entryId]?.challengeId) +
            index.byBlock[q.ref].orEmpty().mapNotNull { index.challenge(it.subject)?.id }
    }.distinct().singleOrNull()
    val targets = remember(index, op, all) {
        val now = System.currentTimeMillis()
        val owners = index.data.caseChallenges(case.id).filter {
            all || (it.status != Status.DONE && !it.isDeferred(now))
        }.sortedByDescending { it.id == suggestion }
        val ids = owners.mapTo(hashSetOf()) { it.id }
        when (op) {
            DomainUse.MODEL -> listOf(case.modelSubject()) + owners.map { it.subject(SubjectKind.MODEL) }
            DomainUse.STRATEGY -> owners.map { it.subject(SubjectKind.STRATEGY) }
            DomainUse.LINK_ACTION, DomainUse.EXECUTE -> index.data.actions.filter {
                it.challengeId in ids && (all || (!it.done && it.cancelledAt == null))
            }.map { it.subject(case.id) }
            DomainUse.RESULT, DomainUse.EVIDENCE -> index.events.values.filter {
                it.caseId == case.id && it.voidedAt == null && index.challenge(it.subject)?.id in ids
            }.sortedByDescending { it.timestamp }.map { it.subject }
            else -> owners.map { it.subject() }
        }
    }
    JournalPage(op.label, close) {
        Text(case.patient, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(8.dp),
            placeholder = { Text("Пошук") }, singleLine = true)
        TextButton(onClick = { all = !all }) { Text(if (all) "Лише активні" else "Показати також завершені й відкладені") }
        val visible = targets.filter { targetLabel(index, it).contains(query.trim(), true) }
        if (visible.isEmpty()) Text("Немає відповідних елементів", Modifier.padding(12.dp))
        LazyColumn {
            items(visible) { s ->
                val suggested = suggestion != null && index.challenge(s)?.id == suggestion
                Text((if (suggested) "Пов’язаний виклик · " else "") + targetLabel(index, s),
                    Modifier.fillMaxWidth().clickable { choose(s) }.padding(14.dp))
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun NewAction(actions: JournalActions, sources: List<BlockSnapshot>, owner: ClinicalChallenge, close: () -> Unit) {
    val index = actions.index.subjects
    val existing = sources.flatMap { index.byBlock[it.ref].orEmpty() }
        .filter { it.subject.kind == SubjectKind.ACTION && it.relation == Relation.BASIS.id }
        .map { it.subject }.distinct()
    var allow by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf(sources.singleOrNull()?.content.orEmpty()) }
    var separate by rememberSaveable { mutableStateOf(false) }
    JournalPage("Створити захід на дошці", close) {
        Text(index.cases.getValue(owner.caseId).patient + " · " + owner.title, Modifier.padding(12.dp))
        SourceList(actions, sources)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            if (!allow && existing.isNotEmpty()) {
                Text("Уже створено захід")
                existing.forEach { SubjectButton(actions, it) }
                TextButton(onClick = { allow = true }) { Text("Створити ще один") }
                TextButton(onClick = close) { Text("Скасувати") }
            } else {
                if (sources.size > 1 && sources.all { it.type == "intention" }) {
                    TextButton(onClick = { separate = !separate }) {
                        Text(if (separate) "Перейти до одного заходу" else "Окремий захід для кожного наміру")
                    }
                }
                if (!separate) OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(),
                    label = { Text("Текст заходу") }, maxLines = 6)
                else sources.forEach { Text(it.content, Modifier.padding(vertical = 6.dp)) }
                Button(enabled = separate || title.isNotBlank(), onClick = {
                    actions.submit(close) { data ->
                        if (!separate) data.createAction(owner, title, sources, allow)
                        else sources.asReversed().fold(data) { next, q -> next.createAction(owner, q.content, listOf(q), allow) }
                    }
                }) { Text(if (separate) "Створити заходи · ${sources.size}" else "Створити захід") }
            }
        }
    }
}

@Composable
internal fun RegisterExecution(actions: JournalActions, action: ClinicalAction,
    sources: List<BlockSnapshot>, close: () -> Unit) {
    val index = actions.index.subjects
    val context = LocalContext.current
    val prior = index.byAction[action.id].orEmpty().filter { it.voidedAt == null }
    var time by rememberSaveable { mutableStateOf<Long?>(null) }
    var now by rememberSaveable { mutableStateOf(sources.isEmpty()) }
    JournalPage("Реєстрація виконання", close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text(index.cases.getValue(actions.caseId).patient + " · " + index.challenges.getValue(action.challengeId).title)
            Text(action.title, style = MaterialTheme.typography.titleMedium)
            for (q in sources) SnapshotText(actions.index, q)
            if (action.done) Text("Захід уже виконано")
            if (action.done && prior.isEmpty()) Text("Окремої реєстрації немає. Час невідомий.")
            for (event in prior.asReversed()) {
                SubjectButton(actions, event.subject)
                if (sources.isNotEmpty()) TextButton(onClick = {
                    actions.submit(close) { it.attach(event.subject, sources, Relation.EXECUTION) }
                }) { Text("Пов’язати з цим виконанням") }
            }
            if (action.cancelledAt != null) Text("План скасовано. Щоб зареєструвати виконання, відкрийте захід знову.")
            if (!action.done && action.cancelledAt == null) {
                TextButton(onClick = { now = true; time = null }) { Text("Зараз") }
                TextButton(onClick = { pickDateTime(context, time ?: System.currentTimeMillis(), false) {
                    time = it
                    now = false
                } }) { Text("Вказати час") }
                TextButton(onClick = { now = false; time = null }) { Text("Час невідомий") }
                Button(onClick = {
                    actions.submit(close) { if (now) it.register(action, sources) else it.register(action, sources, occurredAt = time) }
                }) { Text("Підтвердити · " + if (now) "зараз" else time?.let { formatDate(it) } ?: "час невідомий") }
            }
        }
    }
}
