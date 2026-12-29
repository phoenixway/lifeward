package app.john.clinical.ui.journal

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ui.markdown.MarkdownPreview
import app.john.clinical.ui.markdown.accentColor

private val picksSaver = listSaver<List<BlockPick>,String>(
    save = { picks -> if (picks.size > 256) emptyList() else picks.flatMap { listOf(it.ref.entryId,it.ref.blockId,it.revision) } },
    restore = { values -> values.chunked(3).map { BlockPick(BlockRef(it[0],it[1]),it[2]) } }
)

@Composable
internal fun rememberInteractive(actions: JournalActions): InteractiveJournal {
    val picks = rememberSaveable(actions.caseId,stateSaver = picksSaver) { mutableStateOf(emptyList<BlockPick>()) }
    val search = rememberSaveable(actions.caseId) { mutableStateOf("") }
    val latest = rememberUpdatedState(actions)
    return remember(actions.caseId) { InteractiveJournal(latest,picks,search) }
}

internal class InteractiveJournal(
    latest: State<JournalActions>, selection: MutableState<List<BlockPick>>, search: MutableState<String>,
) {
    private val actions by latest
    private var picks by selection
    var query by search
    private var focus by mutableStateOf<BlockSnapshot?>(null)
    private var dialog by mutableStateOf("")
    private val index get() = actions.index
    private val refs by derivedStateOf { picks.mapTo(hashSetOf()) { it.ref } }
    val active get() = picks.isNotEmpty()

    fun clear() {
        picks = emptyList()
        dismiss()
    }
    private fun dismiss() { focus = null; dialog = "" }

    fun whole(entry: JournalEntry) {
        actions.address(entry) { saved ->
            val group = saved.savedBlocks().filter { it.block.content.isNotBlank() }.map { saved.snapshot(it).pick() }
            picks = picks.toggleGroup(group)
        }
    }

    @Composable
    fun Search() {
        var searching by rememberSaveable { mutableStateOf(query.isNotEmpty()) }
        if (searching) OutlinedTextField(query,{ query = it },Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            singleLine = true,placeholder = { Text("Текст, тип або тег") },
            trailingIcon = { TextButton(onClick = { query = ""; searching = false }) { Text("Закрити") } })
        else Row(Modifier.padding(horizontal = 12.dp),verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(if (active) "Час запису — вибрати весь запис" else "Дотик — дії · утримання — вибір",
                Modifier.weight(1f),style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { searching = true }) { Text("Пошук") }
        }
    }

    @Composable
    fun Header(entry: JournalEntry, time: String) {
        val total = remember(entry) { parseJournal(entry.markdown,entry.syntaxVersion).count { it.content.isNotBlank() } }
        val count = entry.blockIds.orEmpty().count { BlockRef(entry.id,it) in refs }
        TextButton(onClick = { whole(entry) }) { Text(time + " · " + count + "/" + total) }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun Body(entry: JournalEntry, fragments: List<Int>) {
        val blocks = remember(entry) { parseJournal(entry.markdown,entry.syntaxVersion) }
        val colors = MaterialTheme.colorScheme
        for (i in fragments.ifEmpty { blocks.indices.toList() }) {
            val b = blocks.getOrNull(i) ?: continue
            val ref = entry.blockIds?.getOrNull(i)?.let { BlockRef(entry.id,it) }
            val checked = ref in refs
            val typed = b.type != JournalSyntax.plain
            val accent = if (typed) colors.accentColor(b.type) else colors.outlineVariant
            val marked = ref != null && ref.blockId in entry.reviewBlocks.orEmpty()
            val links = ref?.let { index.adjacent[it] }.orEmpty()
            fun select(multi: Boolean) = actions.address(entry) { saved ->
                val q = saved.snapshot(saved.savedBlocks()[i])
                if (multi) picks = picks.toggleGroup(listOf(q.pick()))
                else { focus = q; dialog = "menu" }
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)
                .background(if (checked) colors.primaryContainer else Color.Transparent,MaterialTheme.shapes.small)
                .drawBehind {
                    val line = (if (typed || checked) 3.dp else 1.dp).toPx()
                    drawLine(if (checked) colors.primary else accent,Offset(line/2,0f),Offset(line/2,size.height),line)
                }.semantics { selected = checked }
                .combinedClickable(enabled = b.content.isNotBlank(),onClick = { select(active) },
                    onClickLabel = if (active) "Змінити вибір" else "Дії блока",
                    onLongClickLabel = "Виділити блок",onLongClick = { select(true) })
                .heightIn(min = 40.dp).padding(horizontal = 10.dp,vertical = 6.dp)) {
                if (typed || checked || marked) Text(listOfNotNull(if (checked) "✓" else null,
                    b.type.label, if (marked) "До опрацювання" else null).joinToString(" · "),
                    color = accent.takeIf { typed } ?: colors.primary,style = MaterialTheme.typography.labelMedium)
                val body = b.content.ifBlank { b.rawText }
                if (b.fenced || body.contains("](") || "**" in body || "`" in body) {
                    key(body) { MarkdownPreview(body,Modifier.fillMaxWidth(),interactive = false,highlightTags = true) }
                } else Text(body,style = MaterialTheme.typography.bodyMedium)
                if (!active && links.isNotEmpty()) TextButton(onClick = { actions.history(links.first().here) }) {
                    Text("Пов’язана історія · " + links.size)
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Controls(matches: Map<String,List<Int>>) {
        val single = focus
        val resolved = remember(picks,index) { index.resolvePicks(actions.caseId,picks) }
        if (resolved == null || single != null && index.state(actions.caseId,single) != QuoteState.CURRENT) {
            TextButton(onClick = { clear() }) { Text("Джерело змінилося · скинути вибір") }
            return
        }
        val sources = if (single != null) listOf(single) else resolved
        if (sources.isEmpty()) return
        val groups = sources.groupBy { it.ref.entryId }
        val entries = groups.keys.map { index.entries.getValue(it) }
        val hidden = sources.count { q ->
            val visible = matches[q.ref.entryId]
            visible == null || visible.isNotEmpty() && index.block(actions.caseId,q.ref)?.order !in visible
        }
        val label = "Блоків " + sources.size + " · записів " + entries.size +
            if (hidden > 0) " · поза фільтром " + hidden else ""
        if (active) Surface(tonalElevation = 4.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                Text(label,style = MaterialTheme.typography.labelMedium)
                if (picks.size > 256) Text("Великий вибір може скинутися після виходу з екрана",
                    style = MaterialTheme.typography.labelSmall)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = { dialog = "preview" }) { Text("Вибране") }
                    TextButton(onClick = { dialog = "continue" }) { Text("Продовжити") }
                    TextButton(onClick = { dialog = "use" }) { Text("Використати") }
                    TextButton(onClick = { dialog = "menu" }) { Text("Ще") }
                    TextButton(onClick = { clear() }) { Text("Скинути") }
                }
            }
        }
        val one = sources.singleOrNull()
        when (dialog) {
            "continue" -> ContinueMenu(sources,::dismiss) { dismiss(); actions.reply(sources,it) }
            "use" -> UseBlocks(actions,sources,::dismiss)
            "link" -> if (one != null) LinkEditor(actions,one,null,null,::dismiss)
            "recognize" -> RecognitionPage(actions,entries,sources.mapTo(hashSetOf()) { it.ref.blockId },close = ::dismiss)
            "preview" -> JournalPage("Вибране · " + sources.size,::dismiss) {
                LazyColumn(Modifier.weight(1f)) {
                    items(sources) { q ->
                        Column(Modifier.padding(12.dp)) {
                            Text(q.caption,style = MaterialTheme.typography.labelMedium)
                            MarkdownPreview(q.content,Modifier.fillMaxWidth())
                            TextButton(onClick = {
                                picks = picks.filterNot { it.ref == q.ref }
                                if (!active) dismiss()
                            }) { Text("Прибрати з вибору") }
                        }
                    }
                }
            }
            "menu" -> ModalBottomSheet(onDismissRequest = ::dismiss,
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    Text(if (one == null) label else one.caption,style = MaterialTheme.typography.titleMedium)
                    if (one != null) {
                        Box(Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState())) {
                            MarkdownPreview(one.content,Modifier.fillMaxWidth())
                        }
                        if (!active) Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton(onClick = { picks = listOf(one.pick()); dismiss() }) { Text("Виділити") }
                            TextButton(onClick = { whole(entries.single()); dismiss() }) { Text("Весь запис") }
                        }
                    }
                    for (choice in Continuations.forTypes(sources.map { it.type }).take(4)) {
                        TextButton(onClick = { dismiss(); actions.reply(sources,choice) }) { Text(choice.title) }
                    }
                    HorizontalDivider()
                    TextButton(onClick = { dialog = "continue" }) { Text("Продовжити…") }
                    TextButton(onClick = { dialog = "use" }) { Text("Використати…") }
                    if (one != null) {
                        TextButton(onClick = { dialog = "link" }) { Text("Пов’язати") }
                        TextButton(onClick = {
                            dismiss()
                            actions.editBlock(entries.single(),setOf(index.block(actions.caseId,one.ref)!!.order),null)
                        }) { Text("Редагувати в записі") }
                        TextButton(onClick = { dismiss(); actions.blocks(one.ref.entryId,index.block(actions.caseId,one.ref)?.order) }) {
                            Text("Змінити тип у «Блоках»")
                        }
                    }
                    val ids = sources.mapTo(hashSetOf()) { it.ref.blockId }
                    if (entries.sumOf { e -> e.blockIds.orEmpty().count { it in ids } } == sources.size)
                        TextButton(onClick = { dialog = "recognize" }) { Text("Розпізнати спостереження") }
                    val marked = sources.count { it.ref.blockId in index.entries.getValue(it.ref.entryId).reviewBlocks.orEmpty() }
                    for (mark in listOf(true,false)) {
                        if ((mark && marked == sources.size) || (!mark && marked == 0)) continue
                        TextButton(onClick = { actions.change({ it.markSelection(actions.caseId,sources,mark) },::dismiss) }) {
                            Text(if (mark) "До опрацювання" else "Зняти позначки блоків")
                        }
                    }
                    TextButton(onClick = { actions.copyText(sources.joinToString("\n") { it.content }); dismiss() }) { Text("Копіювати зміст") }
                    TextButton(onClick = {
                        actions.copyText(entries.joinToString("\n\n") { e ->
                            val orders = groups.getValue(e.id).mapTo(hashSetOf()) { index.block(actions.caseId,it.ref)!!.order }
                            e.copyBlocks(orders,true)
                        })
                        dismiss()
                    }) { Text("Копіювати з розміткою") }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}
