package app.john.clinical.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.journal.JournalPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ContextButton(data: Workspace, case: ClinicalCase, change: ChangeWorkspace,
    copyText: (String) -> Unit, journal: () -> Unit, model: () -> Unit, trends: () -> Unit) {
    key(case.id) {
        var open by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { open = true }) { Text(if (case.pauseNote == null) "Контекст" else "Контекст •") }
        // Avoid a labelled return from inline Compose key (invalid D8 marker).
        if (open) ContextDialog(data, case, change, copyText, journal, model, trends) { open = false }
    }
}

@Composable
private fun ContextDialog(data: Workspace, case: ClinicalCase, change: ChangeWorkspace,
    copyText: (String) -> Unit, journal: () -> Unit, model: () -> Unit, trends: () -> Unit,
    close: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var changesOnly by rememberSaveable { mutableStateOf(false) }
    val mark = case.contextMark
    val note = case.pauseNote
    val now = agendaClock()
    val plan = remember(data, now) { data.agenda(now,case.id) }
    val state = remember(data) { mutableStateOf<CaseContext?>(null) }
    LaunchedEffect(state) { state.value = withContext(Dispatchers.Default) { data.caseContext(case.id) } }
    val summary = state.value
    JournalPage("Контекст · " + case.patient, { close() }) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { editing = true }) { Text(if (note == null) "+ Пам’ятка" else "Пам’ятка •") }
            ReasoningButton(data,case,change,copyText)
            AgendaButton(data,case.id,change,copyText)
            TextButton(onClick = { close(); journal() }) { Text("Журнал") }
            TextButton(onClick = { close(); model() }) { Text("Модель") }
            TextButton(onClick = { close(); trends() }) { Text("Динаміка") }
        }
        if (summary == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@JournalPage
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!changesOnly,{ changesOnly = false },label = { Text("Огляд") })
            FilterChip(changesOnly,{ changesOnly = true },label = {
                Text(if (mark == null) "Зміни" else "Зміни · " + summary.changes.size)
            })
            TextButton(onClick = { confirm = true }) { Text("Задати точку") }
        }
        key(changesOnly) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (changesOnly) {
                    item { Text(if (mark == null) "Задайте першу точку для порівняння. Відкриття екрана її не змінює."
                        else "Від " + formatDate(mark.at) + " · нове та змінене за часом події або внесення") }
                    if (summary.removed > 0) item {
                        Text("Замінено або вилучено попередніх версій · " + summary.removed)
                    }
                    if (mark != null && summary.changes.isEmpty() && summary.removed == 0)
                        item { Text("Змін у відстежуваних записах немає") }
                    items(summary.changes) { ContextCard(it) }
                } else {
                    if (note != null) item {
                        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.fillMaxWidth().clickable { editing = true }.padding(12.dp)) {
                                Text("На чому зупинився · " + formatDate(note.at), style = MaterialTheme.typography.labelLarge)
                                Text(note.text)
                            }
                        }
                    }
                    if (plan.isNotEmpty()) item {
                        Text("Далі · у плані " + plan.size, style = MaterialTheme.typography.titleMedium)
                        plan.take(3).forEach { p ->
                            Text(listOfNotNull(if (p.rank(now) == 0) "Негайно" else p.kind.label,
                                p.at?.let { formatDate(it) }, p.title).joinToString(" · "),
                                color = if (p.due(now) || p.rank(now) == 0) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    item {
                        val version = data.domain.latest(case.modelSubject())
                        ExpandText("Модель кейсу" + (version?.changedAt?.let { " · " + formatDate(it) } ?: ""),
                            case.situationModel ?: "Модель не заповнена")
                    }
                    section("Рішення",summary.decisions,1)
                    section("До опрацювання",summary.pending,1)
                    section("Питання без зв’язаної відповіді",summary.questions,1)
                    section("Останні спостереження",summary.readings,3)
                    section("Виконання",summary.executions,2)
                    section("Останні події",summary.recent,3)
                    val challenges = data.caseChallenges(case.id).filter { it.status != Status.DONE }
                    items(challenges) { c ->
                        ExpandText(c.title + " · " + c.status.label, listOfNotNull(c.situationModel,
                            c.response.takeIf { it.isNotBlank() }?.let { "Стратегія · " + it }).joinToString("\n"))
                    }
                }
            }
        }
    }
    if (editing) {
        val expected = remember { note }
        var text by rememberSaveable { mutableStateOf(note?.text.orEmpty()) }
        fun save(value: String) = change({ it.pause(case.id,expected,value,System.currentTimeMillis()) },{ editing = false })
        AlertDialog(onDismissRequest = { editing = false },title = { Text("Пам’ятка · " + case.patient) },
            text = { Column {
                OutlinedTextField(text,{ text = it },placeholder = { Text("На чому зупинився?") },maxLines = 5)
                if (note != null) TextButton(onClick = { save("") }) { Text("Завершити й прибрати") }
            } },
            confirmButton = { TextButton(onClick = { save(text) },enabled = text.isNotBlank()) { Text("Зберегти") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Назад") } })
    }
    if (confirm && summary != null) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Порівнювати відтепер?") },
        text = { Text("Це замінить попередню точку для журналу, версій моделей і стратегій, спостережень, виконань та оцінок. План, звірки й позначки опрацювання залишаться без змін.") },
        confirmButton = { TextButton(onClick = {
            change({ it.markContext(data,case.id,summary,System.currentTimeMillis()) },{ confirm = false; changesOnly = true })
        }) { Text("Задати точку") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Назад") } })
}

private fun LazyListScope.section(title: String, rows: List<ContextRow>, limit: Int) {
    if (rows.isEmpty()) return
    item(key = title) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Text(title + if (rows.size > limit) " · " + rows.size else "",style = MaterialTheme.typography.titleMedium)
        rows.take(if (expanded) 25 else limit).forEach { ContextCard(it) }
        if (rows.size > limit) TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Згорнути" else "Показати " + minOf(25,rows.size))
        }
        if (expanded && rows.size > 25) Text("Решта записів доступна в журналі")
    }
}

@Composable
private fun ContextCard(row: ContextRow) {
    ExpandText(row.label + " · " + formatDate(row.at),listOf(row.body,row.detail).filter { it.isNotBlank() }.joinToString("\n"))
}

@Composable
private fun ExpandText(label: String, body: String) {
    var expanded by remember(label, body) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant,shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(vertical = 2.dp)) {
        Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(10.dp)) {
            Text(label,style = MaterialTheme.typography.labelLarge,color = MaterialTheme.colorScheme.primary)
            if (body.isNotEmpty()) Text(body,maxLines = if (expanded) Int.MAX_VALUE else 3,overflow = TextOverflow.Ellipsis)
        }
    }
}
