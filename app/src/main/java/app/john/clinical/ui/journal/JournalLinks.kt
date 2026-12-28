package app.john.clinical.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.john.clinical.model.*
import app.john.clinical.ui.components.EditorTopBar
import app.john.clinical.ui.components.formatDate
import kotlinx.coroutines.delay

internal val BlockSnapshot.caption get() = Continuations.type(type).label + " · " + formatDate(occurredAt)

@Composable
internal fun RelationMenu(value: String, choose: (Relation) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(Relation.get(value).direct + " ▾") }
        DropdownMenu(open, { open = false }) {
            for (relation in Relation.entries) {
                DropdownMenuItem(text = { Text(relation.direct) }, onClick = { open = false; choose(relation) })
            }
        }
    }
}

@Composable
internal fun JournalPage(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.navigationBarsPadding().imePadding()) {
                EditorTopBar(title, close)
                content()
            }
        }
    }
}

@Composable
internal fun BlockPicker(
    actions: JournalActions, excluded: Set<BlockRef>, dismiss: () -> Unit, choose: (BlockSnapshot) -> Unit,
) {
    val index = actions.index
    val entries = remember(index) { index.data.caseJournal(actions.caseId) }
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(entries, query, excluded) {
        val search = query.trim()
        entries.flatMap { entry ->
            val whole = entry.title.contains(search, true) || entry.allTags().any { it.contains(search, true) }
            parseJournal(entry.markdown, entry.syntaxVersion).mapIndexedNotNull { i, block ->
                val id = entry.blockIds?.get(i)
                if (block.content.isBlank() || (id != null && BlockRef(entry.id, id) in excluded) ||
                    (!whole && !block.content.contains(search, true) && !block.type.label.contains(search, true))) null
                else Triple(entry, i, block)
            }
        }
    }
    JournalPage("Виберіть блок", dismiss) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(8.dp),
            singleLine = true, placeholder = { Text("Текст, тип або тег") })
        if (matches.isEmpty()) Text("Немає збігів", Modifier.padding(12.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(matches) { (entry, order, block) ->
                Column(Modifier.fillMaxWidth().clickable {
                    actions.address(entry) { addressed ->
                        choose(addressed.snapshot(addressed.savedBlocks()[order]))
                    }
                }.padding(12.dp)) {
                    Text(block.type.label + " · " + formatDate(entry.occurredAt) + " · " + entry.title,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(block.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun SnapshotText(index: JournalIndex, quote: BlockSnapshot) {
    val state = index.state(quote.caseId, quote)
    Text(quote.caption, style = MaterialTheme.typography.labelLarge)
    Text(quote.content)
    if (state != QuoteState.CURRENT) Text(state.label, color = MaterialTheme.colorScheme.tertiary)
    if (state == QuoteState.CHANGED) {
        val now = index.current(quote.caseId, quote.ref) ?: return
        Text("Зараз · " + now.caption, style = MaterialTheme.typography.labelLarge)
        Text(now.content)
    }
}

@Composable
internal fun LinkEditor(
    actions: JournalActions, source: BlockSnapshot, target: BlockSnapshot?, edge: JournalLink?, close: () -> Unit,
) {
    var from by remember { mutableStateOf(source) }
    var to by remember { mutableStateOf(target) }
    var relation by remember { mutableStateOf(edge?.relation ?: Relation.RELATED.id) }
    var picking by remember { mutableStateOf(if (target == null) 2 else 0) }
    var error by remember { mutableStateOf<String?>(null) }
    if (picking != 0) {
        val other = if (picking == 1) to?.ref else from.ref
        BlockPicker(actions, setOfNotNull(other), { if (to == null) close() else picking = 0 }) {
            if (picking == 1) from = it else to = it
            picking = 0
            error = null
        }
    }
    val destination = to ?: return
    fun update(data: Workspace) = data.connect(listOf(LinkRequest(from, destination, Relation.get(relation))), edge)
    AlertDialog(onDismissRequest = close, title = { Text("Зв’язок блоків") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SnapshotText(actions.index, from)
                TextButton(onClick = { picking = 1 }) { Text("Замінити перший блок") }
                HorizontalDivider()
                RelationMenu(relation) { relation = it.id; error = null }
                SnapshotText(actions.index, destination)
                TextButton(onClick = { picking = 2 }) { Text("Замінити джерело") }
                if (edge != null) TextButton(onClick = { actions.change({ it.unlink(edge) }, close) }) {
                    Text("Видалити зв’язок", color = MaterialTheme.colorScheme.error)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                try {
                    update(actions.index.data)
                    actions.change({ update(it) }, close)
                } catch (invalid: IllegalArgumentException) {
                    error = invalid.message ?: "Перевірте напрямок і блоки"
                }
            }) { Text("Зберегти") }
        }, dismissButton = { TextButton(onClick = close) { Text("Скасувати") } })
}

@Composable
internal fun OriginalBlock(index: JournalIndex, quote: BlockSnapshot, close: () -> Unit) {
    val block = index.block(quote.caseId, quote.ref)
    if (block == null || quote.lost != null) {
        AlertDialog(onDismissRequest = close, title = { Text("Історична цитата") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { SnapshotText(index, quote) } },
            confirmButton = { TextButton(onClick = close) { Text("Закрити") } })
        return
    }
    val entry = index.entries.getValue(block.entryId)
    val blocks = remember(entry) { entry.savedBlocks() }
    val scroll = rememberLazyListState(block.order)
    var highlight by remember { mutableStateOf(true) }
    LaunchedEffect(block.id) { delay(2400); highlight = false }
    JournalPage(formatDate(entry.occurredAt) + " · " + entry.title, close) {
        LazyColumn(state = scroll, modifier = Modifier.fillMaxSize()) {
            items(blocks, key = { it.id }) {
                val active = it.id == block.id
                Column(Modifier.fillMaxWidth().background(
                    if (active && highlight) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                ).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text((if (active) "↳ " else "") + it.block.type.label,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(it.block.content)
                    if (active && index.state(quote.caseId, quote) == QuoteState.CHANGED) {
                        Text("На час зв’язування · " + quote.caption, color = MaterialTheme.colorScheme.tertiary)
                        Text(quote.content)
                    }
                }
            }
        }
    }
}

@Composable
internal fun RelatedHistory(actions: JournalActions, root: BlockSnapshot, close: () -> Unit) {
    val index = actions.index
    var depth by rememberSaveable { mutableIntStateOf(1) }
    var editing by remember { mutableStateOf<JournalLink?>(null) }
    val visible = remember(index, root, depth) {
        var seen = setOf(root.ref)
        repeat(depth) { seen = index.expand(seen) }
        seen
    }
    val more = remember(visible, index) { index.expand(visible).size > visible.size }
    JournalPage("Пов’язана історія", close) {
        LazyColumn(Modifier.weight(1f)) {
            items(visible.toList()) { ref ->
                val connections = index.adjacent[ref].orEmpty()
                val quote = if (ref == root.ref) root else connections.firstOrNull()?.here ?: return@items
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    if (ref == root.ref) Text("Вибраний блок", color = MaterialTheme.colorScheme.primary)
                    SnapshotText(index, quote)
                    TextButton(onClick = { actions.jump(quote) }) { Text("Відкрити запис") }
                    var limit by remember(ref) { mutableIntStateOf(5) }
                    val shown = connections.filter { it.other.ref in visible }
                    for (connection in shown.take(limit)) {
                        Text(connection.label + " · " + connection.other.caption + " · " +
                            connection.other.content.take(90), Modifier.fillMaxWidth().clickable {
                            editing = connection.link
                        }.padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    if (shown.size > limit) TextButton(onClick = { limit += 10 }) {
                        Text("Ще зв’язків · ${shown.size - limit}")
                    }
                }
                HorizontalDivider()
            }
        }
        if (more) TextButton(onClick = { depth++ }, Modifier.fillMaxWidth()) { Text("Показати наступний рівень") }
        editing?.let { edge ->
            val pool = index.data.journalNetwork.quotes
            val from = pool[edge.source]
            val to = pool[edge.target]
            if (from != null && to != null) LinkEditor(actions, from, to, edge) { editing = null }
        }
    }
}
