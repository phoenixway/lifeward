package app.john.clinical.ui.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import kotlinx.coroutines.delay

@Composable
internal fun EffectButton(actions: JournalActions, actionId: String? = null, executionId: String? = null) {
    val data = actions.index.data
    val subjects = actions.index.subjects
    val case = subjects.cases.getValue(actions.caseId)
    val plans = remember(subjects, case.id, actionId, executionId) {
        data.domain.effects.filter {
            it.caseId == case.id && (actionId == null || it.actionId == actionId) &&
                (executionId == null || it.executionId == executionId)
        }
    }
    fun pending(p: EffectPlan) = p.pending(data, subjects.events[p.executionId])
    val count = plans.count(::pending)
    var open by rememberSaveable(case.id, actionId, executionId) { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Очікування · $count") }
    if (!open) return
    val action = subjects.actions[actionId]
    val event = subjects.events[executionId]
    val writable = case.archivedAt == null
    val canAdd = writable && action != null && if (executionId == null)
        !action.done && action.cancelledAt == null else event != null && event.voidedAt == null
    var creating by rememberSaveable { mutableStateOf(false) }
    var reviewing by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingOnly by rememberSaveable { mutableStateOf(actionId == null && count > 0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val rows = plans.filter { !pendingOnly || pending(it) }.sortedWith(compareBy<EffectPlan> { !pending(it) }
        .thenBy { it.due(subjects.events[it.executionId]) ?: Long.MAX_VALUE })
    JournalPage(case.patient + " · Очікування", { open = false }) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (canAdd) TextButton(onClick = { creating = true }) { Text("+ Очікування") }
            FilterChip(pendingOnly, { pendingOnly = !pendingOnly }, label = { Text("Відкриті · $count із ${plans.size}") })
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
            if (rows.isEmpty()) item {
                Text(if (plans.isNotEmpty()) "Немає відкритих очікувань. Зніміть фільтр для історії."
                    else "Додайте очікування на екрані запланованого заходу або конкретного виконання.")
            }
            items(rows, key = { it.id }) { plan ->
                val linked = subjects.events[plan.executionId]
                val due = plan.due(linked)
                val active = pending(plan)
                val changed = plan.changed(data, linked)
                Text(linked?.title ?: subjects.actions[plan.actionId]?.title.orEmpty(),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(plan.expectation, style = MaterialTheme.typography.titleMedium)
                Text("Сформульовано " + observationTime(plan.createdAt), style = MaterialTheme.typography.bodySmall)
                if (linked != null) {
                    SubjectButton(actions, linked.subject)
                    if (linked.occurredAt != null && plan.createdAt > linked.occurredAt)
                        Text("Додано після фактичного виконання", style = MaterialTheme.typography.labelMedium)
                    if (linked.voidedAt != null) Text("Виконання позначено помилковим", color = MaterialTheme.colorScheme.error)
                    else if (changed) Text("Джерела змінилися · перевірте оцінку", color = MaterialTheme.colorScheme.error)
                } else if (active) Text("Для наступного виконання")
                if (plan.delayMinutes != null) {
                    val timing = when {
                        linked == null -> "через ${plan.delayMinutes} хв після виконання"
                        due == null -> "строк не визначено"
                        active && now >= due -> "час оцінити · " + observationTime(due)
                        else -> observationTime(due)
                    }
                    Text("Контроль · $timing", color = if (active && due != null && now >= due)
                        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
                val assessment = plan.latest
                if (assessment != null) {
                    Text(assessment.verdict.label, style = MaterialTheme.typography.titleSmall)
                    if (assessment.note.isNotBlank()) Text(assessment.note)
                    EffectHistory(actions, plan)
                }
                if (writable && linked != null && linked.voidedAt == null) {
                    TextButton(onClick = { reviewing = plan.id }) {
                        Text(if (assessment == null) "Оцінити" else "Переоцінити")
                    }
                } else if (writable && linked == null && active) {
                    TextButton(onClick = { actions.submit({}) {
                        it.assessEffect(plan, EffectVerdict.CANCELLED, "", emptyList())
                    } }) { Text("Зняти з контролю") }
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
            }
        }
        if (creating && canAdd) {
            var text by rememberSaveable { mutableStateOf("") }
            var minutes by rememberSaveable { mutableStateOf("") }
            JournalPage("Нове очікування", { creating = false }) {
                LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text(case.patient + " · " + (event?.title ?: action.title))
                        Text(if (event == null) "Для наступного виконання" else "Виконано · " +
                            (event.occurredAt?.let(::observationTime) ?: "час невідомий"))
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), maxLines = 5,
                            label = { Text("Що очікую і за чим оцінюватиму") })
                        OutlinedTextField(minutes, { minutes = it }, Modifier.fillMaxWidth(), singleLine = true,
                            isError = minutes.isNotEmpty() && (minutes.toIntOrNull() ?: 0) <= 0,
                            label = { Text("Через скільки хвилин · необов’язково") },
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                        Text("Від фактичного часу виконання. Без системних сповіщень.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(enabled = text.isNotBlank() && (minutes.isEmpty() || (minutes.toIntOrNull() ?: 0) > 0),
                            onClick = { actions.submit({ creating = false }) {
                                it.expectEffect(case.id, action.id, executionId, text, minutes.toIntOrNull())
                            } }) { Text("Зберегти очікування") }
                    }
                }
            }
        }
        plans.find { it.id == reviewing }?.let { plan ->
            subjects.events[plan.executionId]?.let { linked ->
                AssessPage(actions, plan, linked) { reviewing = null }
            }
        }
    }
}

@Composable
private fun EffectHistory(actions: JournalActions, plan: EffectPlan) {
    var history by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { history = true }) { Text("Оцінки та джерела · ${plan.history.size}") }
    if (!history) return
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    JournalPage("Історія оцінок", { history = false }) {
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            item { Text(plan.expectation, style = MaterialTheme.typography.titleMedium) }
            items(plan.history.asReversed()) { result ->
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text(observationTime(result.savedAt) + " · " + result.verdict.label)
                Text("Час виконання при оцінці · " + (result.executionTime?.let(::observationTime) ?: "невідомий"))
                if (result.note.isNotBlank()) Text(result.note)
                for (revision in result.revisions) {
                    val s = actions.observationIndex.revisions.getValue(revision)
                    val old = s.history.single { it.operation == revision }
                    val label = when {
                        s.current.void -> "Помилкова реєстрація · "
                        s.current != old -> "Попередня редакція · "
                        else -> ""
                    }
                    Text(label + old.context.timeLabel() + "\n" + s.summary(actions.index.data.catalog, old),
                        Modifier.fillMaxWidth().clickable { detail = s.id }.padding(vertical = 10.dp),
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        detail?.let { ObservationHub(actions, initial = it) { detail = null } }
    }
}

@Composable
private fun AssessPage(actions: JournalActions, plan: EffectPlan, event: Execution, close: () -> Unit) {
    val index = actions.observationIndex
    val catalog = actions.index.data.catalog
    val at = event.occurredAt
    var selected by rememberSaveable(plan.id) { mutableStateOf(arrayListOf<String>()) }
    var verdict by rememberSaveable(plan.id) { mutableStateOf<EffectVerdict?>(null) }
    var note by rememberSaveable(plan.id) { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val valid = selected.all { id -> index.revisions[id]?.let {
        it.caseId == actions.caseId && !it.current.void && it.current.operation == id
    } == true }
    fun describe(s: ObservationSession): String {
        val t = s.current.context.observedAt
        val relative = when {
            at == null || t == null -> "Порядок невідомий"
            t < at -> "До"
            t > at -> "Після"
            else -> "Збіг часу"
        }
        return relative + " · " + s.current.context.timeLabel() + "\n" + s.summary(catalog)
    }
    JournalPage(actions.index.subjects.cases.getValue(actions.caseId).patient + " · Оцінка", close) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
            item {
                Text(event.title + " · " + (at?.let(::observationTime) ?: "час невідомий"))
                Text(plan.expectation, style = MaterialTheme.typography.titleMedium)
                Text("Часова послідовність сама по собі не доводить причину.", style = MaterialTheme.typography.bodySmall)
                RelatedMaterials(actions, event.subject)
                TextButton(onClick = { picking = true }) { Text("+ Спостереження · ${selected.size}") }
            }
            items(selected, key = { it }) { id ->
                val s = index.revisions[id]
                Text(if (s == null || s.current.void || s.current.operation != id) "Джерело змінено · торкніться, щоб вилучити"
                    else describe(s) + "  ×", Modifier.fillMaxWidth().clickable { selected = ArrayList(selected - id) }
                        .padding(vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
            }
            item {
                ObservationMenu(verdict?.label ?: "Вибрати оцінку", EffectVerdict.entries.toList(), { it.label }) { verdict = it }
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), maxLines = 5,
                    label = { Text("Результат, пояснення, наступний крок") })
                Text(if (verdict == EffectVerdict.CANCELLED) "Для зняття з контролю вилучіть вибрані спостереження."
                    else "Додайте спостереження або пояснення. «Недостатньо даних» залишає контроль відкритим.",
                    style = MaterialTheme.typography.bodySmall)
                Button(enabled = valid && verdict != null && (if (verdict == EffectVerdict.CANCELLED)
                    selected.isEmpty() else selected.isNotEmpty() || note.isNotBlank()), onClick = {
                    val decision = requireNotNull(verdict)
                    val refs = selected.toList()
                    val comment = note
                    actions.submit(close) { it.assessEffect(plan, decision, comment, refs) }
                }) { Text("Зберегти оцінку") }
            }
        }
        if (picking) {
            val visible = remember(index, filter, event, catalog) {
                val sessions = filter?.let { index.history(actions.caseId, it, catalog) }
                    ?: index.byCase[actions.caseId].orEmpty()
                sessions.filterNot { it.current.void }.sortedBy { session ->
                    val t = session.current.context.observedAt
                    if (at == null || t == null) Long.MAX_VALUE else kotlin.math.abs(t - at)
                }
            }
            JournalPage("Спостереження · найближчі до виконання", { picking = false }) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Button(onClick = { picking = false }) { Text("Готово · ${selected.size}") }
                    ObservationMenu(catalog.latest[filter]?.name ?: "Усі параметри",
                        listOf(null) + catalog.latest.values, { it?.name ?: "Усі параметри" }) { filter = it?.id }
                }
                LazyColumn(Modifier.weight(1f)) {
                    if (visible.isEmpty()) item { Text("Немає спостережень за цим фільтром") }
                    items(visible, key = { it.id }) { session ->
                        val id = session.current.operation
                        Row(Modifier.fillMaxWidth().clickable {
                            selected = ArrayList(if (id in selected) selected - id else selected + id)
                        }.padding(10.dp)) {
                            Checkbox(id in selected, null)
                            Text(describe(session))
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
