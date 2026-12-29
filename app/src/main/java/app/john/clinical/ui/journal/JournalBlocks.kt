package app.john.clinical.ui.journal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ChangeWorkspace
import app.john.clinical.ui.components.EditorTopBar
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.markdown.accentColor

internal class JournalActions(
    val index: JournalIndex,
    val caseId: String,
    val change: ChangeWorkspace,
    val copyText: (String) -> Unit,
    val jump: (BlockSnapshot) -> Unit,
    val history: (BlockSnapshot) -> Unit,
    val reply: (List<BlockSnapshot>, Continuation) -> Unit,
    val observationReply: (ObservationSession, Continuation) -> Unit,
    val fromBoard: (ClinicalAction?, Execution?) -> Unit,
    val resume: (() -> Unit)?,
    val delete: (JournalEntry, Boolean) -> Unit,
    val copyHistory: (JournalEntry) -> Unit,
    val editBlock: (JournalEntry, Set<Int>, JournalType?) -> Unit,
    val edit: (String) -> Unit,
    private val browse: (String, Int?) -> Unit,
    val mark: (JournalEntry, Boolean, Set<Int>?) -> Unit,
) {
    fun blocks(id: String, order: Int?) {
        val entry = index.entries[id] ?: return
        if (entry.caseId == caseId) address(entry) { browse(id, order) }
    }

    fun address(entry: JournalEntry, then: (JournalEntry) -> Unit) {
        if (entry.blockIds != null) then(entry)
        else {
            val addressed = entry.addressed()
            change({ current ->
                require(entry.caseId == caseId && entry in current.journalEntries)
                current.copy(journalEntries = current.journalEntries.map { if (it == entry) addressed else it })
            }, { then(addressed) })
        }
    }
}

@Composable
internal fun JournalBlocks(
    actions: JournalActions,
    entry: JournalEntry,
    initial: Int?,
    modifier: Modifier,
    back: () -> Unit,
    copy: (String) -> Unit,
    mark: (Boolean, Set<Int>) -> Unit,
    edit: (Set<Int>, JournalType?) -> Unit,
) {
    val blocks = remember(entry.markdown, entry.syntaxVersion) { parseJournal(entry.markdown, entry.syntaxVersion) }
    var selection by rememberSaveable(entry.id) { mutableStateOf(ArrayList(listOfNotNull(initial))) }
    val orders = selection.filterTo(mutableSetOf()) { it in blocks.indices }
    val selected = orders.map { blocks[it] }
    val marks = entry.reviewBlocks.orEmpty().toSet()
    val marked = orders.count { entry.blockIds?.getOrNull(it) in marks }
    var menu by remember { mutableStateOf(false) }
    var operation by remember { mutableStateOf<BlockOperation?>(null) }
    val snapshots = remember(entry, orders) {
        if (entry.blockIds == null) emptyList() else orders.sorted().map { i ->
            entry.snapshot(requireNotNull(actions.index.block(entry.caseId, BlockRef(entry.id, entry.blockIds[i]))))
        }
    }
    if (operation == BlockOperation.RECOGNIZE) {
        RecognitionPage(actions, listOf(entry), snapshots.mapTo(hashSetOf()) { it.ref.blockId }) { operation = null }
    }
    if (operation == BlockOperation.CONTINUE) {
        ContinueMenu(snapshots, { operation = null }) {
            operation = null
            actions.reply(snapshots, it)
        }
    }
    if (operation == BlockOperation.USE) {
        UseBlocks(actions, snapshots) { operation = null }
    }
    if (operation == BlockOperation.LINK) {
        LinkEditor(actions, snapshots.single(), null, null) { operation = null }
    }
    var types by remember { mutableStateOf(false) }
    val leave = { if (orders.isEmpty()) back() else selection = arrayListOf() }
    BackHandler(onBack = leave)
    Column(modifier) {
        EditorTopBar(if (orders.isEmpty()) "Блоки" else "Вибрано · ${orders.size}", leave) {
            if (orders.isNotEmpty()) TextButton(onClick = { selection = arrayListOf() }) {
                Text("Скинути", color = app.john.clinical.ui.Mint)
            }
        }
        Text(listOf(formatDate(entry.occurredAt), entry.title).filter { it.isNotBlank() }.joinToString(" · "),
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
        if (entry.syntaxVersion == JournalSyntax.LEGACY) {
            Text("Щоб змінювати типи, увімкніть семантичні блоки в меню редактора.",
                Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
        }
        val colors = MaterialTheme.colorScheme
        LazyColumn(Modifier.weight(1f), state = rememberLazyListState(initial ?: 0)) {
            itemsIndexed(blocks) { index, block ->
                val checked = index in orders
                Row(Modifier.fillMaxWidth()
                    .background(if (checked) colors.primaryContainer else Color.Transparent)
                    .toggleable(checked, role = Role.Checkbox) {
                        selection = ArrayList(if (it) orders + index else orders - index)
                    }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(28.dp)) {
                        if (checked) Icon(Icons.Default.Check, "Вибрано", tint = colors.primary)
                        else Text((index + 1).toString(), style = MaterialTheme.typography.labelSmall)
                    }
                    Column(Modifier.weight(1f)) {
                        val flag = entry.blockIds?.getOrNull(index) in marks
                        if (block.type != JournalSyntax.plain || flag) {
                            Text(block.type.label + if (flag) " · До опрацювання" else "",
                                style = MaterialTheme.typography.labelMedium, color = colors.accentColor(block.type))
                        }
                        if (block.content.isNotEmpty()) Text(block.content, style = MaterialTheme.typography.bodyMedium)
                        entry.blockIds?.getOrNull(index)?.let { id ->
                            StructuredIndicator(actions, actions.observationIndex.byBlock[BlockRef(entry.id, id)].orEmpty())
                            SubjectLinks(actions, actions.index.subjects.byBlock[BlockRef(entry.id, id)].orEmpty())
                            val links = actions.index.adjacent[BlockRef(entry.id, id)].orEmpty()
                            if (links.isNotEmpty()) TextButton(onClick = { actions.history(links.first().here) }) {
                                Text("Пов’язана історія · ${links.size}")
                            }
                        }
                    }
                }
            }
        }
        Surface(tonalElevation = 3.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (orders.isEmpty()) {
                    Text("Виберіть один або кілька блоків", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                } else {
                    if (orders.size == 1) TextButton(onClick = { edit(orders, null) }) { Text("Редагувати") }
                    Spacer(Modifier.weight(1f))
                    Box {
                        Button(onClick = { menu = true }) { Text("Дії · ${orders.size}") }
                        DropdownMenu(menu, { menu = false }) {
                            for (op in BlockOperation.entries) {
                                if (op == BlockOperation.HISTORY && snapshots.singleOrNull()?.ref !in actions.index.adjacent.keys) continue
                                if (!op.available(entry, selected, marked)) continue
                                DropdownMenuItem(text = { Text(op.title) }, onClick = {
                                    menu = false
                                    when (op) {
                                        BlockOperation.CONTINUE, BlockOperation.USE, BlockOperation.RECOGNIZE, BlockOperation.LINK -> operation = op
                                        BlockOperation.HISTORY -> actions.history(snapshots.single())
                                        BlockOperation.COPY, BlockOperation.COPY_SOURCE ->
                                            copy(entry.copyBlocks(orders, op == BlockOperation.COPY_SOURCE))
                                        BlockOperation.EDIT -> edit(orders, null)
                                        BlockOperation.CHANGE -> types = true
                                        BlockOperation.PLAIN -> edit(orders, JournalSyntax.plain)
                                        BlockOperation.MARK, BlockOperation.UNMARK -> mark(op == BlockOperation.MARK, orders)
                                    }
                                })
                            }
                        }
                        DropdownMenu(types, { types = false }) {
                            for (type in JournalSyntax.toolsFor(entry.syntaxVersion)) {
                                if (type == JournalSyntax.plain || selected.all { it.type == type }) continue
                                DropdownMenuItem(text = { Text(type.label, color = colors.accentColor(type)) }, onClick = {
                                    types = false
                                    edit(orders, type)
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}
