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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.john.clinical.data.JournalDraft
import app.john.clinical.model.*

@Composable
internal fun ContinueMenu(
    sources: List<BlockSnapshot>, close: () -> Unit, types: List<String> = sources.map { it.type }, start: (Continuation) -> Unit,
) {
    var all by remember { mutableStateOf(false) }
    val options = if (all) JournalSyntax.tools.map { Continuation(it.label, it, Relation.RELATED) }
        else Continuations.forTypes(types)
    AlertDialog(onDismissRequest = close, title = { Text("Продовжити") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (option in options) {
                    Text(option.title, Modifier.fillMaxWidth().clickable { start(option) }.padding(vertical = 13.dp))
                }
                if (!all) TextButton(onClick = { all = true }) { Text("Інший тип…") }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("Скасувати") } })
}

@Composable
internal fun ReplyBar(draft: JournalDraft, actions: JournalActions, update: (JournalDraft) -> Unit) {
    val context = draft.reply ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var choosingTarget by remember { mutableStateOf(false) }
    val sources = context.sources
    val order = draft.replyOrder()
    val first = sources.firstOrNull()
    val changed = sources.any { actions.index.state(actions.caseId, it.snapshot) != QuoteState.CURRENT }
    val title = when {
        order == null && draft.explicitIds.orEmpty().isNotEmpty() -> "Виберіть блок відповіді"
        first == null && draft.entry.observationRevision != null -> "Додаткові джерела"
        first == null && (draft.action != null || draft.execution != null) -> "Блок · ${(order ?: 0) + 1} · Джерела"
        first == null -> "Додати джерело"
        changed -> "Джерело змінилося · Перевірити"
        sources.size > 1 -> "На підставі ${sources.size} блоків"
        else -> Relation.get(first.relation).direct + " · " + first.snapshot.caption
    }
    Surface(Modifier.fillMaxWidth().clickable { open = true }, color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
            Text("↳ $title ▾", style = MaterialTheme.typography.labelMedium,
                color = if (changed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (first != null) Text(first.snapshot.content, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (!open) return
    fun replace(list: List<ReplySource>) = update(draft.copy(reply = context.copy(sources = list)))
    JournalPage("Джерела відповіді", { open = false }) {
        TextButton(onClick = { choosingTarget = true }, enabled = draft.explicitIds.orEmpty().isNotEmpty()) {
            Text(if (order == null) "Вибрати блок відповіді" else "Блок відповіді · ${order + 1} ▾")
        }
        LazyColumn(Modifier.weight(1f)) {
            items(sources) { source ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    RelationMenu(source.relation) { relation ->
                        replace(sources.map { if (it == source) it.copy(relation = relation.id) else it })
                    }
                    SnapshotText(actions.index, source.snapshot)
                    TextButton(onClick = { replace(sources - source) }) { Text("Прибрати джерело") }
                    HorizontalDivider()
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { picking = true }) { Text("Додати джерело") }
            Button(onClick = { open = false }) { Text("Готово") }
        }
        if (picking) BlockPicker(actions, sources.mapTo(mutableSetOf()) { it.snapshot.ref }, { picking = false }) {
            replace(sources + ReplySource(it, Relation.RELATED.id))
            picking = false
        }
        if (choosingTarget) JournalPage("Блок відповіді", { choosingTarget = false }) {
            val blocks = remember(draft.entry.markdown, draft.entry.syntaxVersion) { parseJournal(draft.entry.markdown, draft.entry.syntaxVersion) }
            LazyColumn {
                items(blocks.size) { i ->
                    val block = blocks[i]
                    Text(block.type.label + " · " + block.content, Modifier.fillMaxWidth().clickable {
                        update(draft.selectReplyBlock(i))
                        choosingTarget = false
                    }.padding(14.dp))
                }
            }
        }
    }
}
