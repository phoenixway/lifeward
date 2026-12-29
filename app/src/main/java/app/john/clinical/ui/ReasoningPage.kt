package app.john.clinical.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.journal.*

@Composable
internal fun ReasoningButton(data: Workspace, case: ClinicalCase, change: ChangeWorkspace, copy: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Міркування") }
    if (open) JournalPage("Міркування · " + case.patient, { open = false }) {
        JournalEditorHost(data,case.id,change,Modifier.fillMaxSize(),copy) { actions, _ ->
            ReasoningView(actions)
        }
    }
}

private data class NoteForm(val scenario: Boolean, val decision: BlockSnapshot? = null)

@Composable
private fun ReasoningView(actions: JournalActions) {
    val index = actions.index
    val data = index.data
    val r = remember(index) { Reasoning(index,actions.caseId) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var history by rememberSaveable { mutableStateOf(false) }
    var form by remember { mutableStateOf<NoteForm?>(null) }
    var picker by remember { mutableStateOf<Pair<BlockSnapshot,Boolean>?>(null) }
    var doc by remember { mutableStateOf<Subject?>(null) }
    var selected by remember(index) { mutableStateOf(listOf<BlockSnapshot>()) }
    val tabs = listOf("Гіпотези","Суперечності","Рішення","Якщо → то","Звірка")
    fun conclude(vararg q: BlockSnapshot) {
        actions.reply(q.toList(), Continuation("Висновок",Continuations.type("conclusion"),
            if (q.size == 2) Relation.REVISES else Relation.SUPERSEDES))
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        var menu by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { menu = true },modifier = Modifier.fillMaxWidth()) {
                Text(tabs[tab] + "  ▾  ·  " + (tab + 1) + " з " + tabs.size)
            }
            DropdownMenu(expanded = menu,onDismissRequest = { menu = false }) {
                tabs.forEachIndexed { i, label ->
                    DropdownMenuItem(text = { Text(label) },onClick = { tab = i; menu = false })
                }
            }
        }
        actions.resume?.let { TextButton(onClick = it) { Text("Продовжити чернетку відповіді") } }
        if (tab in listOf(0,1,3)) Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (tab != 1) TextButton(onClick = { form = NoteForm(tab == 3) }) {
                Text(if (tab == 0) "+ Гіпотеза" else "+ Сценарій")
            }
            FilterChip(history,{ history = !history },label = { Text("З історією") })
        }
        if (tab == 0 && selected.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { selected = emptyList() }) { Text("Скинути · " + selected.size) }
            TextButton(enabled = selected.size >= 2,onClick = {
                actions.reply(selected,Continuation("Порівняти",Continuations.type("decision"),Relation.BASIS))
            }) { Text("Рішення на підставі вибраних") }
        }
        key(tab,history) {
            LazyColumn(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (tab) {
                    0 -> {
                        val list = r.hypotheses.filter { history || r.closedBy(it) == null }
                            .sortedByDescending { it in selected }
                        if (list.isEmpty()) item { Text("Додайте гіпотезу тут або позначте блок у журналі як гіпотезу.") }
                        items(list) { q ->
                            Source(actions,q)
                            val done = r.closedBy(q)
                            if (done == null) {
                                Row(Modifier.horizontalScroll(rememberScrollState())) {
                                    FilterChip(q in selected,{ selected = if (q in selected) selected - q else selected + q },
                                        label = { Text("Зіставити") })
                                    TextButton(onClick = { picker = q to true }) { Text("+ За") }
                                    TextButton(onClick = { picker = q to false }) { Text("+ Проти") }
                                    TextButton(onClick = { conclude(q) }) { Text("Завершити з висновком") }
                                }
                            } else Source(actions,done,"Висновок")
                            for (positive in listOf(true,false)) {
                                val label = if (positive) "За" else "Проти"
                                for (s in r.evidence(q,positive)) Source(actions,s,label)
                            }
                            HorizontalDivider()
                        }
                    }
                    1 -> {
                        val list = r.tensions.filter { history || it.resolution == null }
                        if (list.isEmpty()) item { Text("Немає відкритих зв’язків «Суперечить».") }
                        items(list) { conflict ->
                            Source(actions,conflict.first)
                            Source(actions,conflict.second,"Суперечить")
                            when {
                                conflict.stale -> Text("Джерело змінилося. Уточніть зв’язок в історії.")
                                conflict.resolution != null -> Source(actions,conflict.resolution,"Розглянуто")
                                else -> TextButton(onClick = { conclude(conflict.first,conflict.second) }) {
                                    Text("Розглянути й записати висновок")
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    2 -> {
                        if (r.decisions.isEmpty()) item { Text("Рішення з журналу з’являться тут.") }
                        items(r.decisions) { q ->
                            Source(actions,q)
                            for (edge in r.connections(q)) {
                                if (edge.outgoing && edge.link.relation == Relation.BASIS.id) Source(actions,edge.other,"Підстава")
                                if (!edge.outgoing && edge.other.type == "reminder" && edge.link.relation == Relation.BASIS.id)
                                    Source(actions,edge.other,if (r.closedBy(edge.other) == null) "Критерій" else "Завершено")
                                if (!edge.outgoing && edge.link.relation == Relation.REVISES.id) Source(actions,edge.other,"Переглянуто")
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                TextButton(onClick = { form = NoteForm(true,q) }) { Text("+ Критерій перегляду") }
                                TextButton(onClick = { actions.reply(listOf(q),
                                    Continuation("Переглянути рішення",Continuations.type("decision"),Relation.REVISES)) }) {
                                    Text("Переглянути")
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    3 -> {
                        item { Text("Умову перевіряєте ви. Сценарій сам не створює заходів.",style = MaterialTheme.typography.bodySmall) }
                        items(r.scenarios.filter { history || r.closedBy(it) == null }) { q ->
                            Source(actions,q)
                            for (edge in r.connections(q)) if (edge.outgoing && edge.other.type == "decision" &&
                                edge.link.relation == Relation.BASIS.id) Source(actions,edge.other,"Рішення")
                            val done = r.closedBy(q)
                            if (done == null) Row(Modifier.horizontalScroll(rememberScrollState())) {
                                TextButton(onClick = { actions.reply(listOf(q),
                                    Continuation("Рішення",Continuations.type("decision"),Relation.BASIS)) }) { Text("Записати рішення") }
                                TextButton(onClick = { conclude(q) }) { Text("Завершити з висновком") }
                            } else Source(actions,done,"Висновок")
                            HorizontalDivider()
                        }
                    }
                    else -> items(r.documents) { d ->
                        Text(d.title,style = MaterialTheme.typography.titleSmall)
                        Text(data.body(d.subject).ifBlank { "Текст відсутній" })
                        d.changed?.let { Text("Змінено " + formatDate(it)) }
                        Text(d.reviewed?.let { "Звірено " + formatDate(it) } ?: "Немає звірки цієї версії")
                        for (s in d.changedSources) Source(actions,s,"Перевірити джерело")
                        TextButton(onClick = { doc = d.subject }) { Text("Звірити або оновити") }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    doc?.let { DocumentEditor(actions,it,emptyList()) { doc = null } }
    picker?.let { (q,positive) ->
        val excluded = r.connections(q).filter { it.link.relation in listOf(Relation.CONTRADICTS.id,Relation.SUPPORTS.id) }
            .map { it.other.ref }.toSet() + q.ref
        BlockPicker(actions,excluded,{ picker = null }) { source ->
            actions.change({ it.linkEvidence(q,source,positive) },{ picker = null })
        }
    }
    form?.let { f ->
        var text by remember { mutableStateOf("") }
        var response by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { form = null }, title = { Text(if (f.scenario) "Якщо → то" else "Гіпотеза") },
            text = { Column {
                f.decision?.let { Text(it.content,maxLines = 2) }
                OutlinedTextField(text,{ text = it },singleLine = true,
                    label = { Text(if (f.scenario) "Якщо" else "Припущення") })
                if (f.scenario) OutlinedTextField(response,{ response = it },singleLine = true,label = { Text("Тоді") })
            } },confirmButton = { TextButton(enabled = text.isNotBlank() && (!f.scenario || response.isNotBlank()),
                onClick = { actions.submit({ form = null }) {
                    it.reasonNote(actions.caseId,text,response.takeIf { f.scenario },f.decision)
                } }) { Text("У журнал") } },dismissButton = { TextButton(onClick = { form = null }) { Text("Назад") } })
    }
}

@Composable
private fun Source(actions: JournalActions, q: BlockSnapshot, prefix: String = "") {
    Column {
        if (prefix.isNotEmpty()) Text(prefix,style = MaterialTheme.typography.labelLarge,color = MaterialTheme.colorScheme.primary)
        SnapshotText(actions.index,q)
        TextButton(onClick = { actions.history(q) }) { Text("Джерело й історія") }
    }
}
