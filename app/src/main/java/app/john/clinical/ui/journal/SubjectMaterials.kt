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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.john.clinical.ui.actions.ActionScreen
import app.john.clinical.ui.challenge.ChallengeScreen

@Composable
internal fun SubjectLinks(actions: JournalActions, materials: List<Material>) {
    if (materials.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val distinct = materials.distinctBy { it.subject to it.relation }
    for (material in distinct.take(if (expanded) distinct.size else 1)) {
        val prefix = when (material.relation) {
            Relation.BASIS.id -> Relation.BASIS.reverse
            Relation.OUTCOME.id -> "Результат"
            Relation.EXECUTION.id -> "Реєстрація"
            else -> Relation.RELATED.direct
        }
        SubjectButton(actions, material.subject, prefix)
    }
    if (distinct.size > 1) TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Згорнути" else "Усі зв’язки з дошкою · ${distinct.size}")
    }
}

@Composable
internal fun SubjectButton(actions: JournalActions, subject: Subject, prefix: String = "") {
    val index = actions.index.subjects
    val label = index.label(subject) ?: return
    val owner = index.challenge(subject)
    val event = if (subject.kind == SubjectKind.EXECUTION) index.events[subject.id] else null
    var open by rememberSaveable(subject.id, subject.kind) { mutableStateOf(false) }
    val parts = listOfNotNull(prefix.takeIf { it.isNotEmpty() }, subject.kind.label, label,
        event?.let { it.occurredAt?.let { t -> formatDate(t) } ?: "час невідомий" },
        event?.voidedAt?.let { "помилкове" })
    Text(parts.joinToString(" · ") + " ›", Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 8.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, maxLines = 3)
    if (!open) return
    val close = { open = false }
    when (subject.kind) {
        SubjectKind.ACTION, SubjectKind.CHALLENGE -> if (owner != null) {
            Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize()) {
                    val page = Modifier.fillMaxSize().navigationBarsPadding().imePadding()
                    if (subject.kind == SubjectKind.CHALLENGE) {
                        ChallengeScreen(index.data, owner, actions.change, close, actions.copyText, page)
                    } else {
                        ActionScreen(index.data, owner, index.actions.getValue(subject.id), actions.change, close, page, actions)
                    }
                }
            }
        }
        SubjectKind.EXECUTION -> if (event != null) ExecutionDetails(actions, event, close)
        else -> DocumentEditor(actions, subject, emptyList(), close)
    }
}

@Composable
internal fun RelatedMaterials(actions: JournalActions, subject: Subject) {
    val index = actions.index.subjects
    var open by rememberSaveable { mutableStateOf(false) }
    val events = if (subject.kind == SubjectKind.ACTION) index.byAction[subject.id].orEmpty() else emptyList()
    val materials = remember(index, subject) {
        val direct = index.bySubject[subject].orEmpty()
        val related = when (subject.kind) {
            SubjectKind.ACTION -> events.flatMap { index.bySubject[it.subject].orEmpty() }
            SubjectKind.CHALLENGE -> index.data.domain.materials.filter { index.challenge(it.subject)?.id == subject.id }
            else -> direct
        }
        (direct + related).distinct().sortedByDescending { it.quote.occurredAt }
    }
    TextButton(onClick = { open = true }) {
        Text("Пов’язані матеріали · ${materials.size}" + if (events.isEmpty()) "" else "  /  Виконання · ${events.size}")
    }
    if (!open) return
    var picking by remember { mutableStateOf(false) }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val visible = materials.filter { type == null || it.quote.type == type }
    JournalPage(index.label(subject).orEmpty(), { open = false }) {
        Row {
            Box {
                TextButton(onClick = { menu = true }) {
                    Text(type?.let { Continuations.type(it).label } ?: "Усі типи ▾")
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Усі типи") }, onClick = { type = null; menu = false })
                    for (id in materials.map { it.quote.type }.distinct()) {
                        DropdownMenuItem(text = { Text(Continuations.type(id).label) }, onClick = { type = id; menu = false })
                    }
                }
            }
            if (subject.kind != SubjectKind.EXECUTION || index.events[subject.id]?.voidedAt == null)
                TextButton(onClick = { picking = true }) {
                Text(if (subject.kind == SubjectKind.EXECUTION) "+ Наявний результат" else "+ Пов’язати блок")
            }
        }
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            if (type == null) items(events.asReversed()) { SubjectButton(actions, it.subject) }
            items(visible) { material ->
                val label = when (material.relation) {
                    Relation.BASIS.id -> "Підстава"
                    Relation.EXECUTION.id -> "Свідчення виконання"
                    Relation.OUTCOME.id -> "Результат"
                    else -> "Пов’язано"
                }
                Text(label + " · " + material.subject.kind.label, color = MaterialTheme.colorScheme.primary)
                SourceList(actions, listOf(material.quote))
                if (material.subject != subject) SubjectButton(actions, material.subject)
                HorizontalDivider()
            }
        }
        if (picking) {
            val relation = if (subject.kind == SubjectKind.EXECUTION) Relation.OUTCOME else Relation.RELATED
            val used = materials.filter { it.subject == subject && it.relation == relation.id }.mapTo(hashSetOf()) { it.quote.ref }
            BlockPicker(actions, used, { picking = false }) { q ->
                actions.change({ it.attach(subject, listOf(q), relation) }, { picking = false })
            }
        }
    }
}

@Composable
internal fun ExecutionDetails(actions: JournalActions, event: Execution, close: () -> Unit) {
    val index = actions.index.subjects
    val context = LocalContext.current
    val owner = index.challenge(event.subject) ?: return
    val action = index.actions.getValue(event.actionId)
    var confirm by remember { mutableStateOf(false) }
    JournalPage("Виконання · " + index.cases.getValue(event.caseId).patient, close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text(owner.title, style = MaterialTheme.typography.labelLarge)
            Text(event.title, style = MaterialTheme.typography.titleMedium)
            Text("Фактично · " + (event.occurredAt?.let { formatDate(it) } ?: "невідомо"))
            Text("Зареєстровано · " + formatDate(event.recordedAt))
            for (correction in event.corrections) {
                Text("Уточнено " + formatDate(correction.correctedAt) + " · раніше " +
                    (correction.previous?.let { formatDate(it) } ?: "невідомо"), style = MaterialTheme.typography.bodySmall)
            }
            SubjectButton(actions, action.subject(event.caseId))
            EffectButton(actions, action.id, event.id)
            RelatedMaterials(actions, event.subject)
            if (event.voidedAt != null) {
                Text("Помилкова реєстрація · " + formatDate(event.voidedAt), color = MaterialTheme.colorScheme.error)
            } else {
                Button(onClick = { close(); actions.fromBoard(null, event) }) { Text("Додати результат") }
                TextButton(onClick = {
                    pickDateTime(context, event.timestamp, false) { t -> actions.submit({}) { it.correct(event, t) } }
                }) { Text("Уточнити час") }
                if (event.occurredAt != null) TextButton(onClick = { actions.submit({}) { it.correct(event, null) } }) {
                    Text("Час невідомий")
                }
                TextButton(onClick = { confirm = true }) { Text("Скасувати помилкову реєстрацію") }
            }
        }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Позначити виконання помилковим?") },
            text = { Text("Історія та пов’язані результати залишаться доступними.") },
            confirmButton = { TextButton(onClick = { actions.submit(close) { it.correct(event, void = true) } }) {
                Text("Підтвердити")
            } }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("Назад") } })
    }
}
