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
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.Alignment
import kotlinx.serialization.json.Json

internal val JournalActions.observationIndex get() = index.data.observations.index

@Composable
internal fun ObservationHub(
    actions: JournalActions, sources: List<BlockSnapshot> = emptyList(), initial: String? = null,
    linked: List<ObservationSession>? = null, close: () -> Unit,
) {
    val data = actions.index.data
    val caseId = actions.caseId
    val patient = actions.index.subjects.cases.getValue(caseId).patient
    val catalog = data.catalog
    val index = actions.observationIndex
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("journal-drafts", 0)
    val key = "observations/$caseId"
    var pending by remember(caseId) {
        mutableStateOf(prefs.getString(key, null)?.let {
            Json.decodeFromString(ObservationDraft.serializer(), it)
        }?.takeIf { it.caseId == caseId && it.operation !in index.operations })
    }
    var form by rememberSaveable { mutableStateOf(false) }
    var multiple by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var configuring by rememberSaveable { mutableStateOf(false) }
    var trends by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(linked != null) }
    var detail by rememberSaveable { mutableStateOf(initial) }
    var conflict by remember { mutableStateOf(false) }
    fun persist(next: ObservationDraft) {
        prefs.edit().putString(key, Json.encodeToString(ObservationDraft.serializer(), next)).apply()
        pending = next
        form = true
    }
    fun clear() {
        prefs.edit().remove(key).apply()
        pending = null
        form = false
    }
    fun start(next: ObservationDraft) {
        if (pending != null) conflict = true else persist(next)
    }
    fun choose(ids: List<String>) {
        try {
            val roots = catalog.resolve(ids)
            val time = sources.firstOrNull()?.occurredAt ?: System.currentTimeMillis()
            start(ObservationDraft(caseId, roots, ObservationContext(time), sources = sources, timeConfirmed = sources.isEmpty()))
        } catch (e: IllegalArgumentException) {
            Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
        }
    }
    val draft = pending
    if (form && draft != null) {
        ObservationForm(actions, draft, ::persist, ::clear, close) { clear(); close() }
        return
    }
    val session = index.byId[detail]?.takeIf { it.caseId == caseId }
    when {
        session != null -> ObservationDetails(actions, session, { if (initial != null) close() else detail = null },
            correct = { start(session.correctDraft()) }, repeat = {
                try { start(session.repeatDraft(catalog)) } catch (e: IllegalArgumentException) {
                    Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
                }
            }, close = close)
        history -> ObservationHistory(actions, linked, { if (linked == null) history = false else close() }) { detail = it }
        else -> JournalPage("$patient · Спостереження", close) {
            SourceList(actions, sources)
            if (trends) TrendsPage(actions) { trends = false }
            if (pending != null) TextButton(onClick = { form = true }) { Text("Продовжити чернетку · " + draft!!.context.timeLabel()) }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (sources.isEmpty()) TextButton(onClick = { trends = true }) { Text("Динаміка") }
                FilterChip(multiple, { multiple = !multiple; selected = arrayListOf() }, label = { Text("Кілька") })
                TextButton(onClick = { configuring = true }) { Text("Словник і набори") }
                TextButton(onClick = { history = true }) { Text("Історія й інтервали") }
            }
            val active = remember(catalog) { catalog.latest.values.filter(catalog::available) }
            val recent = remember(index, caseId, catalog) {
                val versions = catalog.versions
                data.observations.sessions.asReversed().asSequence().filter { it.caseId == caseId && !it.current.void }
                    .flatMap { it.current.values.asSequence().map { row -> versions.getValue(row.root).id } }
                    .distinct().take(5).toList()
            }
            if (active.isEmpty()) Button(onClick = { configuring = true }) { Text("Створити параметр") }
            CatalogSearch(active) { filtered ->
                val list = filtered.sortedBy { p ->
                    when (p.id) {
                        in catalog.pinned -> -1
                        in recent -> recent.indexOf(p.id)
                        else -> Int.MAX_VALUE
                    }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
                    if (!multiple) items(catalog.presets.sortedByDescending { it.pinned }) { set ->
                        Column(Modifier.fillMaxWidth().clickable { choose(set.parameters) }.padding(vertical = 10.dp)) {
                            Text((if (set.pinned) "★ " else "") + set.name + " · набір · " + set.parameters.size,
                                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            if (set.description.isNotBlank()) Text(set.description, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    items(list) { p ->
                        val label = when (p.id) {
                            in catalog.pinned -> "★ "
                            in recent -> "◷ "
                            else -> ""
                        }
                        Row(Modifier.fillMaxWidth().clickable {
                            if (!multiple) choose(listOf(p.id))
                            else selected = ArrayList(if (p.id in selected) selected - p.id else selected + p.id)
                        }.padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (multiple) Checkbox(p.id in selected, null)
                            Text(label + p.name, Modifier.weight(1f))
                            Text(p.unit.ifBlank { p.kind.label }, style = MaterialTheme.typography.labelMedium)
                        }
                        HorizontalDivider()
                    }
                }
            }
            if (multiple) Button(onClick = { choose(selected) }, enabled = selected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()) { Text("Ввести значення · " + selected.size) }
            if (configuring) CatalogEditor(actions) { configuring = false }
        }
    }
    if (conflict) AlertDialog(onDismissRequest = { conflict = false }, title = { Text("Є чернетка спостереження") },
        text = { Text("Завершіть або відкиньте її перед новою реєстрацією.") },
        confirmButton = { TextButton(onClick = { conflict = false; form = true }) { Text("Відкрити чернетку") } },
        dismissButton = { TextButton(onClick = { conflict = false }) { Text("Назад") } })
}

@Composable
private fun ObservationHistory(actions: JournalActions, linked: List<ObservationSession>?, close: () -> Unit,
    choose: (String) -> Unit) {
    val catalog = actions.index.data.catalog
    val index = actions.observationIndex
    val case = actions.caseId
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var active by rememberSaveable { mutableStateOf(false) }
    val visible = remember(index, filter, active, linked) {
        val base = when {
            active -> index.active(case, catalog)
            filter != null -> index.history(case, requireNotNull(filter), catalog)
            else -> index.byCase[case].orEmpty()
        }
        val allowed = linked?.mapTo(hashSetOf()) { it.id }
        base.filter { allowed == null || it.id in allowed }
    }
    val data = actions.index.data
    val notes by produceState<List<BlockSnapshot>>(emptyList(),data,case,linked) {
        value = if (linked != null) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            data.textObservations(case)
        }
    }
    var onlyText by rememberSaveable { mutableStateOf(false) }
    val text = if (active || filter != null) emptyList() else notes
    val merged = remember(visible,text,onlyText) { mergeReadings(if (onlyText) emptyList() else visible,text) }
    JournalPage(actions.index.subjects.cases.getValue(case).patient + " · Історія", close) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (linked == null) FilterChip(onlyText, {
                onlyText = !onlyText
                active = false
                filter = null
            },label = { Text("Текстові · " + notes.size) })
            ObservationMenu(catalog.latest[filter]?.name ?: "Усі параметри",
                listOf(null) + catalog.latest.values, { it?.name ?: "Усі параметри" }) {
                filter = it?.id
                onlyText = false
                active = false
            }
            FilterChip(active, { active = !active; filter = null; onlyText = false }, label = { Text("Без завершення") })
        }
        LazyColumn {
            items(merged, key = { row -> when (row) {
                is ReadingRow.Session -> "s/" + row.session.id
                is ReadingRow.Note -> "n/" + row.quote.ref
            } }) { row ->
                when (row) {
                    is ReadingRow.Session -> ObservationSummary(actions,row.session,{ choose(row.session.id) })
                    is ReadingRow.Note -> Column(Modifier.fillMaxWidth().clickable { actions.jump(row.quote) }.padding(12.dp)) {
                        Text("Текст · час запису " + formatDate(row.at),style = MaterialTheme.typography.labelMedium)
                        Text(row.quote.content)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ObservationSummary(actions: JournalActions, s: ObservationSession, open: () -> Unit) {
    val label = s.current.context.timeLabel()
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 8.dp, horizontal = 10.dp)) {
        val recorded = if (s.current.context.observedAt != s.recordedAt) " · запис " + observationTime(s.recordedAt) else ""
        Text("Спостереження · $label" + recorded, color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelMedium)
        if (s.current.void) Text("Помилкова реєстрація", color = MaterialTheme.colorScheme.error)
        Text(s.summary(actions.index.data.catalog), style = MaterialTheme.typography.bodyMedium, maxLines = 5)
    }
}

@Composable
internal fun ObservationRow(actions: JournalActions, sessions: List<ObservationSession>) {
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (sessions.size > 1) TextButton(onClick = { expanded = !expanded }) {
        Text("Серія · ${sessions.size} " + if (expanded) "▴" else "▾")
    }
    for (s in sessions.take(if (expanded) sessions.size else 1)) ObservationSummary(actions, s) { detail = s.id }
    if (detail != null) ObservationHub(actions, initial = detail) { detail = null }
    HorizontalDivider()
}

@Composable
internal fun StructuredIndicator(actions: JournalActions, sessions: List<ObservationSession>) {
    if (sessions.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        val changed = sessions.any { s -> s.current.sources.any { actions.index.state(s.caseId, it) != QuoteState.CURRENT } }
        Text("Структуровано · " + sessions.sumOf { it.current.values.size } + if (changed) " · Джерело змінилося" else "")
    }
    if (open) ObservationHub(actions, linked = sessions) { open = false }
}

@Composable
private fun ObservationDetails(actions: JournalActions, session: ObservationSession, back: () -> Unit,
    correct: () -> Unit, repeat: () -> Unit, close: () -> Unit) {
    val catalog = actions.index.data.catalog
    val versions = catalog.versions
    val index = actions.observationIndex
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showSeries by rememberSaveable { mutableStateOf(false) }
    var continuation by remember { mutableStateOf(false) }
    val series = index.bySeries[session.series].orEmpty()
    JournalPage(actions.index.subjects.cases.getValue(session.caseId).patient + " · Деталі", back) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = repeat) { Text("Повторити") }
            if (!session.current.void) {
                TextButton(onClick = correct) { Text("Виправити / час") }
                TextButton(onClick = { continuation = true }) { Text("Продовжити") }
            }
            TextButton(onClick = {
                actions.copyText(session.current.context.timeLabel() + "\n" + session.summary(catalog))
            }) { Text("Копіювати") }
        }
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            item {
                Text("Записано " + observationTime(session.recordedAt))
                val original = session.history.first()
                original.recognition?.let { trace ->
                    Text("Розпізнано · " + trace.rule + if (trace.corrected) " · уточнено" else "")
                    Text(original.sources.single().content.substring(trace.start, trace.end))
                }
                if (session.history.size > 1) TextButton(onClick = { showHistory = !showHistory }) {
                    Text("Історія версій · ${session.history.size}")
                }
                if (series.isNotEmpty()) TextButton(onClick = { showSeries = !showSeries }) { Text("Серія · ${series.size}") }
            }
            if (showSeries) items(series.asReversed()) { s ->
                Text(s.current.context.timeLabel() + " · " + s.summary(catalog) + if (s.current.void) " · помилкове" else "")
            }
            items(session.history.asReversed().take(if (showHistory) session.history.size else 1)) { revision ->
                val meta = revision.context
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (revision.void) Text("Помилкова реєстрація", color = MaterialTheme.colorScheme.error)
                if (revision.operation != session.id) Text("Виправлено " + observationTime(revision.savedAt) + " " + revision.reason)
                Text("Спостереження · " + meta.timeLabel(), style = MaterialTheme.typography.titleMedium)
                for ((root, rows) in revision.values.groupBy { it.root }) {
                    val parent = versions.getValue(root)
                    if (parent.kind == ValueKind.COMPOSITE) Text(parent.name + " · v" + catalog.number(parent))
                    for (row in rows) {
                        val p = versions.getValue(row.version)
                        Text(p.name + " · v" + catalog.number(p) + " · " + p.behavior.label)
                        Text(row.value.display(p), style = MaterialTheme.typography.titleMedium)
                        if (p.kind == ValueKind.ORDINAL) {
                            p.options.filter { it.id in row.value.optionIds && it.description.isNotBlank() }.forEach {
                                Text(it.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (p.behavior == TemporalBehavior.INTERVAL)
                            Text(row.end?.let { "Завершено " + observationTime(it) } ?: "Завершення не зареєстровано")
                    }
                }
                Text("Джерело · " + meta.source.label)
                if (meta.method.isNotBlank()) Text("Метод · " + meta.method)
                if (meta.tags.isNotEmpty()) Text("Контекст · " + meta.tags.joinToString(", "))
                if (meta.comment.isNotBlank()) Text("Уточнення · " + meta.comment)
                if (meta.note.isNotBlank()) Text("Примітка · " + meta.note)
                SourceList(actions, revision.sources)
            }
        }
        if (continuation) ContinueMenu(emptyList(), { continuation = false }, listOf(JournalSyntax.TEXT_OBSERVATION)) {
            close()
            actions.observationReply(session, it)
        }
    }
}
