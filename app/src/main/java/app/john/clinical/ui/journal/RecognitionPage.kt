package app.john.clinical.ui.journal

import android.content.SharedPreferences
import android.widget.Toast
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ui.components.pickDateTime
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json

private fun ObservationCandidate.key() = "recognition/" + id
private fun RecognitionEdit.encode() = Json.encodeToString(RecognitionEdit.serializer(), detached())

private data class ReviewRow(
    val c: ObservationCandidate, val edit: RecognitionEdit, val previous: Registration,
) {
    val done get() = previous.session != null && previous.conflict == null
    val clear get() = c.clear && previous.conflict == null
    val proposal get() = c.alternatives[edit.alternative]
}

private data class Scan(val rows: List<ReviewRow>, val entries: Int, val blocks: Int, val skipped: Int,
    val stale: List<RecognitionEdit>)

private suspend fun scan(
    data: Workspace, entries: List<JournalEntry>, blocks: Set<String>?, prefs: SharedPreferences,
    progress: suspend (Int) -> Unit,
): Scan = withContext(Dispatchers.Default) {
    val history = RecognitionHistory(data)
    val rows = mutableListOf<ReviewRow>()
    var inspected = 0
    var skipped = 0
    for ((i, entry) in entries.withIndex()) {
        val result = data.catalog.recognizer.recognize(entry, blocks, check = { ensureActive() })
        inspected += result.blocks
        skipped += result.skipped
        for (c in result.candidates) {
            val previous = history.registration(c)
            val edit = prefs.getString(c.key(), null)?.let {
                Json.decodeFromString(RecognitionEdit.serializer(), it).restore(c)
            } ?: RecognitionEdit(c.draft(c.alternatives.first()), entry.id)
            rows += ReviewRow(c, edit, previous)
        }
        if (i % 20 == 0) progress(i + 1)
    }
    val ids = entries.mapTo(hashSetOf()) { it.id }
    val active = rows.mapTo(hashSetOf()) { it.c.id }
    val stale = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith("recognition/") || key.removePrefix("recognition/") in active || value !is String) null
        else Json.decodeFromString(RecognitionEdit.serializer(), value).takeIf {
            it.entryId in ids && (blocks == null || it.blockId in blocks) &&
                it.draft.operation !in data.observations.index.operations &&
                it.draft.caseId == entries.firstOrNull()?.caseId
        }
    }
    Scan(rows, entries.size, inspected, skipped, stale)
}

@Composable
internal fun RecognitionPage(
    actions: JournalActions, entries: List<JournalEntry>, blocks: Set<String>? = null,
    choosePeriod: Boolean = false, close: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("journal-drafts", 0) }
    val data = actions.index.data
    val caseId = actions.caseId
    var started by rememberSaveable { mutableStateOf(!choosePeriod) }
    var from by rememberSaveable { mutableStateOf<Long?>(null) }
    var to by rememberSaveable { mutableStateOf<Long?>(null) }
    var round by remember { mutableIntStateOf(0) }
    val included = remember(entries, from, to) {
        entries.filter { it.caseId == caseId && it.occurredAt >= (from ?: Long.MIN_VALUE) &&
            it.occurredAt <= (to?.plus(59999) ?: Long.MAX_VALUE) }
    }
    val patient = actions.index.subjects.cases.getValue(caseId).patient
    JournalPage("$patient · Розпізнавання", close) {
        if (!started) {
            Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                Text("Записи в поточному фільтрі · " + included.size)
                Text("Аналіз охопить повний текст цих записів. Збереження лише після перевірки.")
                TextButton(onClick = { pickDateTime(context, from ?: included.lastOrNull()?.occurredAt, false) { from = it } }) {
                    Text("Від · " + (from?.let(::observationTime) ?: "початку"))
                }
                TextButton(onClick = { pickDateTime(context, to ?: System.currentTimeMillis(), false) { to = it } }) {
                    Text("До · " + (to?.let(::observationTime) ?: "кінця"))
                }
                TextButton(onClick = { from = null; to = null }) { Text("Скинути період") }
                Button(enabled = included.isNotEmpty(), onClick = { started = true }) { Text("Аналізувати") }
                var auto by remember { mutableStateOf(prefs.getBoolean("auto-recognition", false)) }
                FilterChip(auto, {
                    auto = !auto
                    prefs.edit().putBoolean("auto-recognition", auto).apply()
                }, label = { Text("Шукати після збереження запису") })
            }
        } else key(round, remember(data.catalog.definitions, data.catalog.archived, data.observations, included, blocks) { Any() }) {
            var scanResult by remember { mutableStateOf<Scan?>(null) }
            var progress by remember { mutableIntStateOf(0) }
            var failed by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                try {
                    scanResult = scan(data, included, blocks, prefs) { withContext(Dispatchers.Main) { progress = it } }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) { failed = true }
            }
            val result = scanResult
            if (result == null) {
                Text(if (failed) "Аналіз не завершено. Перевірте словник." else "Проаналізовано $progress / " + included.size,
                    Modifier.padding(12.dp))
                TextButton(onClick = close) { Text("Зупинити й закрити") }
            } else ReviewResults(actions, result, prefs, { round++ }, if (choosePeriod) ({ started = false }) else null)
        }
    }
}

@Composable
private fun ColumnScope.ReviewResults(
    actions: JournalActions, scan: Scan, prefs: SharedPreferences, repeat: () -> Unit, period: (() -> Unit)?,
) {
    val data = actions.index.data
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val edits = remember { mutableStateMapOf<String, RecognitionEdit>() }
    val selection = remember { mutableStateMapOf<String, Boolean>() }
    var stale by remember { mutableStateOf(scan.stale) }
    var showStale by remember { mutableStateOf(false) }
    if (stale.isNotEmpty()) TextButton(onClick = { showStale = true }) {
        Text("Джерело або правило змінилося · попередні правки " + stale.size)
    }
    if (showStale) JournalPage("Попередні правки", { showStale = false }) {
        Text("Зіставте з поточним текстом вручну. Ці правки не будуть застосовані автоматично.",
            Modifier.padding(12.dp))
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            items(stale) { value ->
                val d = value.draft
                val source = actions.index.entries[value.entryId]
                HorizontalDivider()
                Text(d.preview(data.catalog))
                Text(d.context.timeLabel() + " · " + d.context.source.label + " " + d.context.method)
                Text((d.context.tags + d.context.comment + d.context.note).joinToString(" "))
                if (source != null) Text(source.markdown)
                TextButton(onClick = {
                    prefs.edit().remove("recognition/" + d.operation).apply()
                    stale = stale - value
                }) { Text("Прибрати попередню правку") }
            }
        }
    }
    var rejected by remember { mutableStateOf(false) }
    var parameter by remember { mutableStateOf<String?>(null) }
    var entry by remember { mutableStateOf<String?>(null) }
    var pickEntry by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val decisions = data.recognitionDecisions
    val parameters = remember(scan) { scan.rows.flatMap { it.c.alternatives.map { a -> a.parameter.name } }
        .groupingBy { it }.eachCount() }
    val groups = remember(scan) { scan.rows.map { it.c.source }.distinctBy { it.ref.entryId } }
    val visible = remember(parameter, entry, rejected, decisions) {
        scan.rows.filter { row ->
            (parameter == null || row.c.alternatives.any { it.parameter.name == parameter }) &&
                (entry == null || row.c.source.ref.entryId == entry) &&
                (rejected || decisions[row.c.id]?.rejected != true)
        }
    }
    fun current(row: ReviewRow) = edits[row.c.id]?.let { row.copy(edit = it) } ?: row
    fun update(row: ReviewRow, value: RecognitionEdit) {
        val updated = value.copy(blockId = row.c.source.ref.blockId)
        edits[row.c.id] = updated
        selection.remove(row.c.id)
        prefs.edit().putString(row.c.key(), updated.encode()).apply()
        error = null
    }
    val selected = visible.filter { it.c.id in selection }.map(::current)
    val stats = remember(scan) {
        "Записи " + scan.entries + " · блоки " + scan.blocks + " · збіги " + scan.rows.size +
            "\nУточнити " + scan.rows.count { !it.clear && !it.done } + " · зареєстровано " +
            scan.rows.count { it.done } + " · конфлікти " + scan.rows.count { it.previous.conflict != null } +
            if (scan.skipped == 0) "" else "\nПропущено надто довгих або складних рядків · " + scan.skipped
    }
    Text(stats, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        ObservationMenu(parameter ?: "Параметри", listOf<String?>(null) + parameters.keys,
            { name -> name?.let { "$it · " + parameters[it] } ?: "Усі параметри" }) { parameter = it; selection.clear() }
        TextButton(onClick = { pickEntry = true }) { Text(if (entry == null) "Записи ▾" else "Один запис ▾") }
        if (pickEntry) JournalPage("Записи зі збігами", { pickEntry = false }) {
            TextButton(onClick = { entry = null; selection.clear(); pickEntry = false }) { Text("Усі записи") }
            LazyColumn {
                items(groups) { q ->
                    Text(observationTime(q.occurredAt) + " · " + q.content.take(70),
                        Modifier.fillMaxWidth().clickable {
                            entry = q.ref.entryId
                            selection.clear()
                            pickEntry = false
                        }.padding(12.dp))
                }
            }
        }
        FilterChip(rejected, { rejected = !rejected; selection.clear() }, label = { Text("Показати відхилені") })
        TextButton(onClick = repeat) { Text("Повторити аналіз") }
        period?.let { TextButton(onClick = it) { Text("Період") } }
    }
    if (visible.isEmpty()) Text("Немає пропозицій за цими правилами й фільтрами", Modifier.padding(12.dp))
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp)) {
        items(visible, key = { it.c.id }) { original ->
            val row = current(original)
            val id = row.c.id
            CandidateRow(actions, row, id in selection, decisions[id], { value -> update(row, value) },
                toggle = { if (selection.remove(id) == null) selection[id] = true },
                decide = { reject ->
                    selection.remove(id)
                    actions.submit({}) { it.decide(row.c, reject) }
                })
        }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
            TextButton(onClick = {
                selection.clear()
                for (row in visible) if (row.clear && !row.done && row.c.id !in decisions) selection[row.c.id] = true
            }) { Text("Усі однозначні") }
            TextButton(onClick = { selection.clear() }) { Text("Зняти вибір") }
        }
        Button(enabled = selected.isNotEmpty() && selected.all { it.edit.draft.timeConfirmed } && !busy, onClick = {
            busy = true
            error = null
            scope.launch {
                try {
                    val next = withContext(Dispatchers.Default) {
                        data.confirmCandidates(actions.caseId, selected.map { ReviewedCandidate(it.c, it.edit) })
                    }
                    actions.submit({
                        val change = prefs.edit()
                        selected.forEach { change.remove(it.c.key()) }
                        change.apply()
                        Toast.makeText(context, "Зареєстровано · " + selected.size, Toast.LENGTH_SHORT).show()
                    }) { next }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    error = (failure as? IllegalArgumentException)?.message ?: "Перевірте дані або повторіть аналіз"
                } finally { busy = false }
            }
        }) { Text("Підтвердити · " + selected.size) }
    }
    if (selected.isNotEmpty()) {
        fun time(at: Long?) {
            busy = true
            scope.launch {
                val updated = withContext(Dispatchers.Default) {
                    selected.associate { row ->
                        val d = row.edit.draft
                        val value = row.edit.copy(blockId = row.c.source.ref.blockId,
                            draft = d.copy(context = d.context.copy(observedAt = at,
                                precision = if (at == null) TimePrecision.UNKNOWN else TimePrecision.EXACT),
                                timeConfirmed = true))
                        row.c.id to (value to value.encode())
                    }
                }
                val batch = prefs.edit()
                for ((id, pair) in updated) {
                    edits[id] = pair.first
                    batch.putString("recognition/" + id, pair.second)
                }
                batch.apply()
                busy = false
                error = null
            }
        }
        val missing = selected.count { !it.edit.draft.timeConfirmed }
        if (missing > 0) Text("Уточніть час · $missing", Modifier.padding(horizontal = 12.dp),
            style = MaterialTheme.typography.labelMedium)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (selected.all { it.c.source.occurredAt == selected.first().c.source.occurredAt }) {
                val at = selected.first().c.source.occurredAt
                TextButton(enabled = !busy, onClick = { time(at) }) { Text("Час запису · " + observationTime(at)) }
            }

            TextButton(enabled = !busy, onClick = { pickDateTime(context, selected.first().c.source.occurredAt, false) { time(it) } }) {
                Text("Спільний час…")
            }
            TextButton(enabled = !busy, onClick = { time(null) }) { Text("Час усіх невідомий") }
        }
    }
}

@Composable
private fun CandidateRow(
    actions: JournalActions, row: ReviewRow, selected: Boolean, decision: RecognitionDecision?,
    update: (RecognitionEdit) -> Unit, toggle: () -> Unit, decide: (Boolean?) -> Unit,
) {
    val c = row.c
    val edit = row.edit
    val d = edit.draft
    val catalog = actions.index.data.catalog
    val p = catalog.versions.getValue(d.roots.single())
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    val session = row.previous.session
    val highlight = MaterialTheme.colorScheme.tertiaryContainer
    val ink = MaterialTheme.colorScheme.onTertiaryContainer
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!row.done && decision == null) Checkbox(selected, onCheckedChange = { toggle() },
            enabled = row.clear || edit.reviewed)
        Column(Modifier.weight(1f).clickable { expanded = !expanded }.padding(vertical = 8.dp)) {
            Text((if (c.series == null) "" else "Серія · ") + p.name, style = MaterialTheme.typography.titleSmall)
            if (row.done && session != null) {
                Text(session.summary(catalog), style = MaterialTheme.typography.bodyMedium)
                Text(session.current.context.timeLabel(), style = MaterialTheme.typography.labelMedium)
            } else {
                Text(d.preview(catalog), style = MaterialTheme.typography.bodyMedium)
                if (row.proposal.units.isNotEmpty()) Text(row.proposal.units.joinToString(), style = MaterialTheme.typography.bodySmall)
                Text(if (d.timeConfirmed) d.context.timeLabel() else "Уточніть час",
                    style = MaterialTheme.typography.labelMedium)
            }
            Text(c.fragment, maxLines = 2, color = MaterialTheme.colorScheme.primary)
        }
        if (!row.done && decision == null) TextButton(onClick = { editing = true }) { Text("Уточнити") }
    }
    if (expanded || !row.clear && !row.done) {
        Text(row.proposal.quality.label + " · " + row.proposal.rule + " · " + row.proposal.units.joinToString(),
            style = MaterialTheme.typography.bodySmall)
        if (c.alternatives.size > 1) Text("Варіантів · " + c.alternatives.size + ". Виберіть під час уточнення.")
        for (warning in c.warnings + listOfNotNull(row.proposal.warning, row.previous.conflict))
            Text(warning, color = MaterialTheme.colorScheme.error)
    }
    if (expanded) {
        Text("Запис · " + observationTime(c.source.occurredAt) + " · " + c.time?.explanation.orEmpty())
        val markdown = actions.index.entries.getValue(c.source.ref.entryId).markdown
        val range = c.documentRange
        val start = (range.first - 320).coerceAtLeast(0)
        val end = (range.last + 321).coerceAtMost(markdown.length)
        Text(buildAnnotatedString {
            append(markdown.substring(start, end))
            addStyle(SpanStyle(color = ink, background = highlight), range.first - start, range.last + 1 - start)
        })
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        if (session != null) TextButton(onClick = { details = true }) {
            Text(if (session.current.void) "Скасовано · історія" else "Уже внесено · перегляд")
        }
        if (decision != null) TextButton(onClick = { decide(null) }) {
            Text((if (decision.rejected) "Відхилено" else "Відкладено") + " · повернути")
        } else if (!row.done) {
            TextButton(onClick = { decide(false) }) { Text("Відкласти") }
            TextButton(onClick = { decide(true) }) { Text("Відхилити") }
        }
    }
    if (details && session != null) ObservationHub(actions, initial = session.id) { details = false }
    if (editing) JournalPage("Перевірити · " + p.name, { editing = false }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text(c.fragment)
            Text(c.source.caption)
            Text(row.proposal.quality.label + " · " + row.proposal.rule)
            Text(row.proposal.units.joinToString())
            for (warning in c.warnings + listOfNotNull(row.proposal.warning, row.previous.conflict))
                Text(warning, color = MaterialTheme.colorScheme.error)
            if (c.alternatives.size > 1) {
                Text("Можливі відповідності")
                for ((i, alt) in c.alternatives.withIndex()) {
                    val alternative = c.draft(alt)
                    TextButton(onClick = { update(RecognitionEdit(alternative, edit.entryId, i)) }) {
                        Text((if (i == edit.alternative) "✓ " else "") + alt.parameter.name + " · " + alternative.preview(catalog))
                    }
                }
            }
            ObservationMenu("Інший параметр", catalog.latest.values.filter { catalog.available(it) }, { it.caption }) {
                update(edit.copy(draft = d.copy(roots = listOf(it.version), inputs = emptyMap(),
                    series = c.series?.let { group -> recognitionKey(group, it.version) }), reviewed = false))
            }
            val fields = catalog.versions.fields(d.roots)
            for (field in fields) key(field.key) {
                ObservationInput(field, d.inputs[field.key] ?: FieldInput(), remember { FocusRequester() }, null) {
                    update(edit.copy(draft = d.copy(inputs = d.inputs + (field.key to it)), reviewed = false))
                }
            }
            c.time?.let { Text(it.explanation) }
            ObservationClock(d) { update(edit.copy(draft = it)) }
            ObservationMetadata(actions, d.context) { update(edit.copy(draft = d.copy(context = it))) }
        }
        Button(onClick = {
            update(edit.copy(reviewed = true))
            editing = false
        }, modifier = Modifier.fillMaxWidth()) { Text(if (row.previous.conflict == null) "Перевірено" else "Реєструвати окремо") }
    }
}
