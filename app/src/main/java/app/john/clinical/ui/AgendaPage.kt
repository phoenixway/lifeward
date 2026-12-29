package app.john.clinical.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.components.pickDateTime
import app.john.clinical.ui.journal.*
import kotlinx.coroutines.delay

@Composable
internal fun agendaClock(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(10_000)
        }
    }
    return now
}

private fun timeText(at: Long, now: Long): String {
    val minutes = kotlin.math.abs(at - now) / 60000
    val duration = if (minutes < 60) "$minutes хв" else "${minutes/60} год ${minutes%60} хв"
    val prefix = when {
        at > now -> if (minutes < 1) "Менш ніж за хвилину" else "Через $duration"
        minutes == 0L -> "Час настав"
        else -> "Прострочено на $duration"
    }
    return prefix + " · " + formatDate(at)
}

@Composable
internal fun AgendaButton(
    data: Workspace, caseId: String?, change: ChangeWorkspace, copyText: (String) -> Unit,
) {
    var open by rememberSaveable(caseId) { mutableStateOf(false) }
    val now = agendaClock()
    val rows = remember(data, caseId, now) { data.agenda(now, caseId) }
    val due = rows.count { it.due(now) }
    TextButton(onClick = { open = true }) {
        Text(if (due == 0) "План" else "План · $due", color = if (due > 0)
            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
    if (!open) return
    var all by rememberSaveable { mutableStateOf(caseId == null) }
    var onlyDue by rememberSaveable { mutableStateOf(false) }
    val cases = remember(data.cases) { data.cases.associateBy { it.id } }
    val visible = if (all && caseId != null) remember(data, now) { data.agenda(now) } else rows
    val list = if (onlyDue) visible.filter { it.due(now) } else visible
    var scheduling by remember { mutableStateOf<AgendaItem?>(null) }
    var target by remember { mutableStateOf<AgendaItem?>(null) }
    var history by rememberSaveable { mutableStateOf(false) }
    var reminders by rememberSaveable { mutableStateOf(false) }
    JournalPage(if (all) "План · усі кейси" else "План · " + cases[caseId]?.patient, { open = false }) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            FilterChip(onlyDue, { onlyDue = !onlyDue }, label = { Text("Настав час · " + visible.count { it.due(now) }) })
            if (caseId != null) FilterChip(all, { all = !all }, label = { Text("Усі кейси") })
            if (!all && caseId != null && cases[caseId]?.reviewAt == null) {
                TextButton(onClick = { scheduling = AgendaItem(caseId, AgendaKind.REVIEW, "Кейс") }) { Text("+ Перегляд кейсу") }
            }
            TextButton(onClick = { history = true }) { Text("Історія") }
            TextButton(onClick = { reminders = true }) { Text("Сповіщення") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp)) {
            if (list.isEmpty()) item { Text(if (onlyDue) "Немає строків, що настали" else "План порожній",
                Modifier.padding(vertical = 16.dp)) }
            items(list) { row ->
                val c = row.challenge
                val label = when {
                    row.kind == AgendaKind.RETURN && row.due(now) -> "Повернувся"
                    row.rank(now) == 0 -> "Негайно"
                    else -> row.kind.label
                }
                Column(Modifier.fillMaxWidth().clickable {
                    if (row.kind == AgendaKind.REVIEW) scheduling = row else target = row
                }.padding(vertical = 8.dp)) {
                    Text(cases[row.caseId]?.patient.orEmpty() + " · " + label, style = MaterialTheme.typography.labelLarge,
                        color = if (row.due(now) || row.rank(now) == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    Text(row.title, style = MaterialTheme.typography.titleMedium)
                    val context = listOfNotNull(c?.title?.takeIf { it != row.title }, row.execution?.title,
                        c?.horizon?.label, if (c?.isDeferred(now) == true) "відкладено" else null)
                    if (context.isNotEmpty()) Text(context.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    if (row.at != null) Text(timeText(row.at, now), style = MaterialTheme.typography.bodyMedium)
                    if (row.kind == AgendaKind.EFFECT && row.at == null) Text("Без визначеного строку")
                }
                if (row.kind == AgendaKind.RETURN && c != null) TextButton(onClick = {
                    change({ w ->
                        require(c in w.challenges)
                        w.editChallenge(c.id) { it.copy(deferredUntil = null, returnWhen = null) }
                    }, {})
                }) { Text(if (c.isDeferred(now)) "Повернути зараз" else "Повернення враховано") }
                if (row.kind == AgendaKind.REVIEW && c != null)
                    TextButton(onClick = { target = row }) { Text("Відкрити виклик") }
                HorizontalDivider()
            }
        }
        if (reminders) ReminderSettings(data) { reminders = false }
        scheduling?.let { row ->
            ScheduleDialog(row, cases.getValue(row.caseId).patient, change) { scheduling = null }
        }
        if (history) JournalPage("Проведені перегляди", { history = false }) {
            val reviewed = data.checkpointReviews.asReversed().filter { (all || it.caseId == caseId) && cases[it.caseId]?.archivedAt == null }
            LazyColumn(contentPadding = PaddingValues(12.dp)) {
                if (reviewed.isEmpty()) item { Text("Ще немає підтверджених переглядів") }
                items(reviewed) { r ->
                    Text(cases[r.caseId]?.patient.orEmpty() + " · " +
                        (data.challenges.find { it.id == r.challengeId }?.title ?: "Кейс"))
                    Text("План " + observationTime(r.due) + "\nПереглянуто " + observationTime(r.reviewed) +
                        (r.next?.let { "\nНаступний " + observationTime(it) } ?: ""), style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                }
            }
        }
        target?.let { row ->
            val patient = cases.getValue(row.caseId).patient
            JournalPage(patient + " · " + row.kind.label, { target = null }) {
                JournalEditorHost(data, row.caseId, change, Modifier.fillMaxSize(), copyText) { actions, _ ->
                    val subject = row.execution?.subject ?: row.action?.subject(row.caseId) ?: row.challenge?.subject()
                    if (subject != null) {
                        Text(row.title, Modifier.padding(12.dp))
                        SubjectButton(actions, subject, "Відкрити")
                        if (row.execution != null) EffectButton(actions, row.execution.actionId, row.execution.id)
                        if (row.challenge != null && row.execution == null) {
                            val current = data.challenges.find { it.id == row.challenge.id && it.status != Status.DONE }
                            if (current != null) TextButton(onClick = {
                                target = null
                                scheduling = AgendaItem(row.caseId, AgendaKind.REVIEW, current.title, current.reviewAt, current)
                            }) { Text("Наступний перегляд") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduleDialog(row: AgendaItem, patient: String, change: ChangeWorkspace, close: () -> Unit) {
    val context = LocalContext.current
    var next by rememberSaveable { mutableStateOf<Long?>(null) }
    val now = agendaClock()
    var minutes by rememberSaveable { mutableStateOf("") }
    val allowed = (next?.let { it > now } ?: true) && (minutes.isEmpty() || next != null)
    fun save(review: Boolean) {
        val at = next
        change({ it.scheduleReview(row.caseId, row.challenge?.id, at, row.at, review) }, close)
    }
    AlertDialog(onDismissRequest = close, title = { Text("$patient · ${row.title}") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            row.at?.let { Text("Поточний строк · " + timeText(it, now)) }
            Text("Наступний перегляд")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (n in listOf(5,15,30,60,120)) TextButton(onClick = {
                    minutes = ""
                    next = afterMinutes(System.currentTimeMillis(), n)
                }) { Text("+$n хв") }
            }
            OutlinedTextField(minutes, { raw ->
                minutes = raw.take(9)
                next = minutes.toIntOrNull()?.takeIf { it > 0 }?.let { afterMinutes(System.currentTimeMillis(), it) }
            }, singleLine = true, label = { Text("Або через скільки хвилин") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
            OutlinedButton(onClick = { pickDateTime(context, next ?: row.at?.takeIf { it > now }, true) {
                minutes = ""
                next = it
            } }) {
                Text(next?.let(::formatDate) ?: "Дата й час")
            }
            if (next != null) TextButton(onClick = { minutes = ""; next = null }) { Text("Без наступного строку") }
            if (!allowed) Text("Виберіть майбутній час", color = MaterialTheme.colorScheme.error)
            if (row.at != null) {
                TextButton(enabled = allowed, onClick = { save(true) }) {
                    Text(if (next == null) "Переглянуто · завершити" else "Переглянуто й запланувати")
                }
            }
        }
    }, confirmButton = {
        TextButton(enabled = allowed && next != row.at, onClick = { save(false) }) {
            Text(if (next == null) "Зняти строк" else if (row.at == null) "Запланувати" else "Перенести")
        }
    }, dismissButton = { TextButton(onClick = close) { Text("Назад") } })
}
