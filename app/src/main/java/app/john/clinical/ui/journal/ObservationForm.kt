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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import android.widget.Toast

@Composable
internal fun ObservationForm(
    actions: JournalActions, draft: ObservationDraft, persist: (ObservationDraft) -> Unit,
    abandon: () -> Unit, close: () -> Unit, finish: () -> Unit,
) {
    val data = actions.index.data
    val catalog = data.catalog
    val index = data.observations.index
    val context = LocalContext.current
    val fields = remember(catalog, draft.roots) { catalog.versions.fields(draft.roots) }
    val historic = remember(draft.roots, catalog) { draft.editing == null && draft.historical(catalog) }
    val previous = draft.editing?.let { index.byId[it] }
    val duplicate = draft.sources.any { it !in previous?.current?.sources.orEmpty() && index.byBlock[it.ref].orEmpty().isNotEmpty() }
    var allowHistoric by remember { mutableStateOf(false) }
    var allowRepeat by remember(draft.sources) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    var pick by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf<ObservationSession?>(null) }
    val series = draft.series?.let { index.bySeries[it] }.orEmpty()
    val requests = remember(fields) { fields.map { FocusRequester() } }
    val scroll = rememberScrollState()
    fun update(value: ObservationDraft) {
        error = null
        persist(value)
    }
    fun save(again: Boolean, void: Boolean = false) {
        val submitting = if (again && draft.series == null) draft.copy(series = draft.operation) else draft
        val next = try {
            data.record(submitting, historic = allowHistoric, repeatSource = allowRepeat, void = void)
        } catch (failure: IllegalArgumentException) {
            error = failure.message?.takeUnless { it == "Failed requirement." }
                ?: "Перевірте джерело, час і значення"
            return
        }
        actions.submit({
            Toast.makeText(context, if (void) "Позначено помилковим" else "Збережено", Toast.LENGTH_SHORT).show()
            if (again) persist(submitting.next(System.currentTimeMillis())) else finish()
        }) { next }
    }
    JournalPage(actions.index.subjects.cases.getValue(draft.caseId).patient +
        if (draft.editing != null) " · Виправлення" else " · Спостереження", close) {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            ObservationClock(draft, ::update)
            TextButton(onClick = { details = !details }) { Text(if (details) "Згорнути" else "Контекст") }
            if (draft.series != null && draft.editing == null && draft.inputs.isEmpty()) {
                TextButton(onClick = finish) { Text("Завершити серію") }
            } else TextButton(onClick = { discard = true }) { Text("Відкинути") }
        }
        if (draft.sources.isNotEmpty()) SourceList(actions, draft.sources)
        if (series.isNotEmpty()) {
            val recent = series.last()
            TextButton(onClick = { last = recent }) {
                Text("Серія · ${series.size} · " + recent.summary(catalog), maxLines = 1)
            }
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LearnRule(actions, draft)
            if (historic) FilterChip(allowHistoric, { allowHistoric = !allowHistoric },
                label = { Text("Підтвердити введення за попередньою версією") })
            if (duplicate) FilterChip(allowRepeat, { allowRepeat = !allowRepeat },
                label = { Text("Уже структуровано · зареєструвати ще одне") })
            if (details) {
                ObservationMetadata(actions, draft.context) { update(draft.copy(context = it)) }
                TextButton(onClick = { pick = true }) { Text("+ Джерело журналу") }
            }
            draft.sources.forEach { q ->
                val state = actions.index.state(draft.caseId, q)
                if (details || state != QuoteState.CURRENT) {
                    Text(q.caption + " · " + state.label)
                    Row {
                        TextButton(onClick = { update(draft.copy(sources = draft.sources - q)) }) { Text("Відв’язати") }
                        TextButton(onClick = { pick = true }) { Text("Додати інший блок") }
                    }
                }
            }
            fields.forEachIndexed { i, field ->
                if (field.root != field.parameter && fields.getOrNull(i - 1)?.root != field.root) {
                    Text(field.root.name + " · v" + catalog.number(field.root), style = MaterialTheme.typography.titleSmall)
                }
                if (historic || previous != null) Text(field.parameter.name + " · v" + catalog.number(field.parameter),
                    style = MaterialTheme.typography.labelSmall)
                val input = draft.inputs[field.key] ?: FieldInput()
                val following = (i + 1 until fields.size).firstOrNull { j ->
                    val p = fields[j]
                    (p.parameter.kind.numeric || p.parameter.kind == ValueKind.TEXT) &&
                        (draft.inputs[p.key]?.status ?: ValueStatus.VALUE) == ValueStatus.VALUE
                }
                ObservationInput(field, input, requests[i], following?.let { requests[it] }) {
                    update(draft.copy(inputs = draft.inputs + (field.key to it)))
                }
            }
            if (previous != null) {
                ObservationText("Причина виправлення", draft.reason) { update(draft.copy(reason = it)) }
                TextButton(onClick = { confirming = true }) { Text("Позначити реєстрацію помилковою") }
            }
        }
        error?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { save(false) }, modifier = Modifier.weight(1f)) {
                Text(if (draft.series != null && previous == null) "Зберегти й завершити" else "Зберегти")
            }
            if (previous == null) OutlinedButton(onClick = { save(true) }, modifier = Modifier.weight(1f)) {
                Text("Зберегти й наступне")
            }
        }
        LaunchedEffect(draft.operation) {
            val first = fields.first()
            if ((first.parameter.kind.numeric || first.parameter.kind == ValueKind.TEXT) &&
                (draft.inputs[first.key]?.status ?: ValueStatus.VALUE) == ValueStatus.VALUE) {
                scroll.scrollTo(0)
                requests.first().requestFocus()
            }
        }
        if (pick) BlockPicker(actions, draft.sources.mapTo(hashSetOf()) { it.ref }, { pick = false }) {
            pick = false
            update(draft.copy(sources = draft.sources + it))
        }
        if (confirming || discard) AlertDialog(
            onDismissRequest = { confirming = false; discard = false },
            title = { Text(if (discard) "Відкинути чернетку?" else "Позначити всю цю реєстрацію помилковою?") },
            confirmButton = { TextButton(onClick = {
                if (discard) abandon() else { confirming = false; save(false, true) }
            }) { Text("Підтвердити") } },
            dismissButton = { TextButton(onClick = { confirming = false; discard = false }) { Text("Назад") } })
        last?.let { item ->
            JournalPage("Серія", { last = null }) {
                LazyColumn {
                    items(series.asReversed()) { s ->
                        Text(s.current.context.timeLabel() + " · " + s.summary(catalog) +
                            if (s.current.void) " · помилкове" else "", Modifier.padding(12.dp))
                    }
                }
                if (!item.current.void && draft.inputs.isEmpty()) TextButton(onClick = {
                    last = null
                    persist(item.correctDraft())
                }) { Text("Виправити останнє") }
            }
        }
    }
}
