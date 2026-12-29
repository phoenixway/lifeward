package app.john.clinical.ui.journal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import app.john.clinical.ui.Mint
import app.john.clinical.ui.components.EditorTopBar
import app.john.clinical.data.JournalDraft
import app.john.clinical.data.forEditing
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.markdown.exportWithRelations
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.components.pickDateTime
import app.john.clinical.ui.markdown.MarkdownInput
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun JournalEditorHost(
    data: Workspace,
    caseId: String,
    change: ChangeWorkspace,
    modifier: Modifier,
    copyText: (String) -> Unit,
    challenge: ClinicalChallenge? = null,
    content: @Composable (openEntry: JournalActions, addEntry: () -> Unit) -> Unit,
) {
    var openedId by rememberSaveable(caseId, challenge?.id) { mutableStateOf<String?>(null) }
    val contentState = rememberSaveableStateHolder()
    val context = LocalContext.current
    val drafts = remember { context.getSharedPreferences("journal-drafts", android.content.Context.MODE_PRIVATE) }
    val newKey = "new/$caseId/${challenge?.id.orEmpty()}"
    var browse by rememberSaveable { mutableStateOf<String?>(null) }
    var initialBlock by rememberSaveable { mutableStateOf<Int?>(null) }
    var target by rememberSaveable { mutableStateOf<Int?>(null) }
    var undoType by remember { mutableStateOf<JournalDraft?>(null) }
    val index = remember(data) { JournalIndex(data) }
    var justSaved by remember(caseId) { mutableStateOf<String?>(null) }
    val replyKey = "reply/$caseId"
    val pending = drafts.getString(replyKey, null)?.takeUnless { it in index.entries }
    var history by remember { mutableStateOf<BlockSnapshot?>(null) }
    var jump by remember { mutableStateOf<BlockSnapshot?>(null) }
    var conflict by remember { mutableStateOf(false) }
    fun resumeReply() {
        browse = null
        openedId = pending
        target = null
    }
    fun deleteEntry(source: JournalEntry, keep: Boolean, done: () -> Unit) {
        change({ it.deleteJournalEntry(caseId, source.id, keep) }, done)
    }
    fun begin(next: JournalDraft) {
        drafts.edit().putString(replyKey, next.entry.id)
            .putString("entry/$caseId/${next.entry.id}", next.encode()).apply()
        target = next.entry.markdown.length
        browse = null
        openedId = next.entry.id
    }
    val actions = JournalActions(
        index, caseId, change, copyText, editBlock = { source, orders, type ->
            val key = "entry/$caseId/${source.id}"
            val draft = drafts.getString(key, null)?.let(JournalDraft.Companion::decode)
                ?: JournalDraft(source.forEditing(), emptyMap())
            val located = draft.locate(source, orders)
            val editing = JournalEditing(draft.entry.markdown, draft.entry.syntaxVersion)
            val offset = located?.minOrNull()?.let { editing.blocks[it].sourceRange.first }
            val edit = if (type != null && offset != null)
                editing.retype(located, type, offset) else null
            when {
                offset == null -> Toast.makeText(context,
                    "У чернетці блок змінився. Перевірте текст у редакторі.", Toast.LENGTH_LONG).show()
                type != null && edit == null -> Toast.makeText(context,
                    "Перевірте межі блока та розмітку коду в редакторі.", Toast.LENGTH_LONG).show()
                edit != null -> {
                    undoType = draft
                    drafts.edit().putString(key, draft.apply(edit, source).encode()).apply()
                }
            }
            target = edit?.start ?: offset
            browse = null
            openedId = source.id
        }, jump = { jump = it }, history = { history = it },
        reply = { sources, choice ->
            if (pending != null) conflict = true
            else begin(JournalDraft.continuation(sources, choice, challenge?.id))
        },
        observationReply = { session, choice ->
            if (pending != null) conflict = true
            else {
                require(session.caseId == caseId)
                val prefix = if (choice.output == JournalSyntax.plain) "" else choice.output.marker + " "
                val entry = JournalEntry(UUID.randomUUID().toString(), caseId, System.currentTimeMillis(), "", prefix,
                    syntaxVersion = JournalSyntax.CURRENT, observationRevision = session.current.operation)
                val ids = entry.withBlockIds(null).blockIds.orEmpty()
                begin(JournalDraft(entry, emptyMap(), ids, ReplyContext(emptyList(), ids.singleOrNull(), choice.output.id, false)))
            }
        },
        fromBoard = { action, event ->
            if (pending != null) conflict = true
            else begin(JournalDraft.fromBoard(caseId, action, event))
        },
        resume = if (pending == null) null else ({ resumeReply() }),
        delete = { source, keep -> deleteEntry(source, keep) {} },
        copyHistory = { copyText(data.exportWithRelations(it)) },
        edit = { target = null; openedId = it },
        browse = { entryId, order -> initialBlock = order; browse = entryId },
        mark = { entry, mark, orders -> change({ it.reviewJournalEntry(entry, mark, orders) }, {}) },
    )
    if (conflict) AlertDialog(onDismissRequest = { conflict = false },
        title = { Text("Є незавершена відповідь") },
        text = { Text("Завершіть її або додайте вибрані джерела в редакторі відповіді.") },
        confirmButton = { TextButton(onClick = { conflict = false; resumeReply() }) { Text("Відкрити чернетку") } },
        dismissButton = { TextButton(onClick = { conflict = false }) { Text("Скасувати") } })
    history?.let { RelatedHistory(actions, it) { history = null } }
    jump?.let { OriginalBlock(index, it) { jump = null } }
    val recent = index.entries[justSaved]
    if (recent != null && recent.caseId == caseId) {
        LaunchedEffect(recent) {
            val count = withContext(Dispatchers.Default) {
                runCatching {
                    val history = RecognitionHistory(data)
                    data.catalog.recognizer.recognize(recent).candidates.count {
                        it.id !in data.recognitionDecisions && history.registration(it).session == null
                    }
                }.getOrDefault(0)
            }
            if (count > 0) Toast.makeText(context,
                "Розпізнано · $count. Перевірте через меню запису.", Toast.LENGTH_LONG).show()
            justSaved = null
        }
    }
    val id = openedId
    if (id == null) {
        val source = data.journalEntries.find { it.caseId == caseId && it.id == browse }
        if (source != null) {
            JournalBlocks(actions, source, initialBlock, modifier, { browse = null }, copyText,
                mark = { mark, orders -> actions.mark(source, mark, orders) },
                edit = { orders, type -> actions.editBlock(source, orders, type) })
        } else contentState.SaveableStateProvider("journal-parent") {
            content(actions, {
                target = null
                openedId = drafts.getString(newKey, null) ?: UUID.randomUUID().toString()
            })
        }
        return
    }
    key(id) {
        val entry = data.journalEntries.find { it.id == id && it.caseId == caseId }
        val draftKey = "entry/$caseId/$id"
        val restored = remember {
            drafts.getString(draftKey, null)?.let { JournalDraft.decode(it) }
        }
        val original = remember {
            entry?.forEditing() ?: JournalEntry(
                id, caseId, restored?.entry?.occurredAt ?: System.currentTimeMillis(), "", "", challenge?.id,
                syntaxVersion = restored?.entry?.syntaxVersion ?: JournalSyntax.CURRENT,
            )
        }
        var draft by remember { mutableStateOf(restored ?: JournalDraft(original, emptyMap())) }
        val record = draft.entry
        val iconChanges = draft.iconChanges
        val icons = remember(data.journalTagIcons, iconChanges) {
            data.journalTagIcons.toMutableMap().apply {
                iconChanges.forEach { (tag, icon) -> if (icon == null) remove(tag) else put(tag, icon) }
            }
        }
        val changed = record != original || icons != data.journalTagIcons || draft.reply != null
        val stale = draft.execution?.let { it !in data.domain.executions || it.voidedAt != null } == true ||
            draft.action?.let { it !in data.actions } == true
        val canSave = draft.canSave() && !stale
        fun clearDraft() {
            val edit = drafts.edit().remove(draftKey)
            if (drafts.getString(replyKey, null) == id) edit.remove(replyKey)
            if (drafts.getString(newKey, null) == id) edit.remove(newKey)
            edit.apply()
        }
        fun persist(next: JournalDraft, explicit: Boolean = false) {
            if (next.entry.markdown != draft.entry.markdown || next.entry.syntaxVersion != draft.entry.syntaxVersion) {
                undoType = if (explicit) draft else null
            }
            if (draft.reply?.sources != next.reply?.sources && !explicit) undoType = null
            draft = next
            if (next.reply == null && next.entry == original && next.iconChanges.isEmpty()) {
                clearDraft()
                return
            }
            val edit = drafts.edit().putString(draftKey, next.encode())
            if (entry == null) edit.putString(if (next.reply == null) newKey else replyKey, id)
            edit.apply()
        }
        fun update(next: JournalEntry, changes: Map<String, String?> = draft.iconChanges) {
            persist(draft.copy(entry = next, iconChanges = changes,
                explicitIds = draft.explicitIds.takeIf { next.syntaxVersion == draft.entry.syntaxVersion }))
        }
        val close = { if (openedId == id) { undoType = null; openedId = null } }
        val finish: () -> Unit = {
            clearDraft()
            close()
        }
        fun save(mark: Boolean) {
            val saving = draft
            change({ current ->
                require(current.journalEntries.find { it.id == id } == entry)
                require(saving.reply != null || record.challengeId == null || current.challenges.any { it.id == record.challengeId && it.caseId == caseId })
                saving.commit(current, mark).copy(journalTagIcons = icons)
            }, {
                if (draft == saving) {
                    if (drafts.getBoolean("auto-recognition", false)) justSaved = id
                    finish()
                }
            })
        }
        val challengeTitle = data.journalChallengeTitle(record)
        val popular = remember(data.journalEntries) {
            data.journalEntries.flatMap { it.allTags() }.groupingBy { it }.eachCount()
                .entries.sortedByDescending { it.value }.map { it.key }
        }
        var titleFocused by remember { mutableStateOf(false) }
        var preview by rememberSaveable { mutableStateOf(false) }
        var menu by remember { mutableStateOf(false) }
        var deleting by rememberSaveable { mutableStateOf(false) }
        var discard by rememberSaveable { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val back: () -> Unit = {
            when {
                preview -> preview = false
                changed -> discard = true
                else -> finish()
            }
        }
        BackHandler(onBack = back)
        if (discard) {
            AlertDialog(
                onDismissRequest = { discard = false },
                title = { Text("Залишити чернетку?") },
                text = { Text(if (draft.reply != null) "Відкрийте «Чернетка відповіді» в журналі кейсу." else "Щоб продовжити, знову відкрийте цей запис або натисніть «Новий запис» там, де його створили.") },
                confirmButton = { TextButton(onClick = close) { Text("Залишити") } },
                dismissButton = { TextButton(onClick = finish) { Text("Відкинути") } },
            )
        }
        if (deleting && entry != null) {
            DeleteJournalDialog({ deleting = false }) { keep ->
                deleting = false
                deleteEntry(entry, keep, finish)
            }
        }
        Column(modifier) {
            EditorTopBar(if (draft.reply != null) "Продовження" else if (entry == null) "Новий запис" else "Запис журналу", back) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Дії запису", tint = Mint) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        undoType?.takeIf { it.entry.id == id }?.let { before ->
                            DropdownMenuItem(text = { Text("Скасувати зміну блока") }, onClick = {
                                menu = false
                                undoType = null
                                persist(draft.copy(entry = record.copy(markdown = before.entry.markdown),
                                    explicitIds = before.explicitIds, reply = before.reply))
                            })
                        }
                        DropdownMenuItem(
                            text = { Text("Зберегти для опрацювання") },
                            enabled = canSave,
                            onClick = { menu = false; save(true) },
                        )
                        if (original.syntaxVersion == JournalSyntax.LEGACY) {
                            val enabled = record.syntaxVersion != JournalSyntax.LEGACY
                            DropdownMenuItem(
                                text = { Text(if (enabled) "Повернути звичайний текст" else "Увімкнути семантичні блоки") },
                                onClick = {
                                    menu = false
                                    update(record.copy(syntaxVersion = if (enabled) JournalSyntax.LEGACY else JournalSyntax.CURRENT))
                                },
                            )
                        }
                        if (entry != null) DropdownMenuItem(text = { Text("Видалити запис") }, onClick = {
                            menu = false
                            deleting = true
                        })
                    }
                }
                IconButton(enabled = changed && canSave, onClick = {
                    save(false)
                }) {
                    Icon(Icons.Default.Check, "Зберегти", tint = if (changed && canSave) Mint else Mint.copy(alpha = 0.45f))
                }
            }
            if (record.syntaxVersion == 1) Text("Синтаксис 1 · «Спостереження» тут означає «Факт». Для окремого типу створіть новий запис.",
                Modifier.padding(horizontal = 12.dp),style = MaterialTheme.typography.labelSmall)
            val boardTitle = draft.execution?.title ?: draft.action?.title
            if (boardTitle != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val label = when {
                        stale -> "Джерело змінилось"
                        draft.execution != null -> "Результат · «Результат», «Факт» або «Спостереження»"
                        else -> "Захід"
                    }
                    Text("$label · $boardTitle", Modifier.weight(1f).padding(start = 12.dp),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    TextButton(onClick = { persist(draft.copy(execution = null, action = null)) }) { Text("Відв’язати") }
                }
            }
            record.observationRevision?.let { revision ->
                val session = data.observations.index.revisions[revision]
                if (session != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(session.summary(data.catalog, session.history.single { it.operation == revision }),
                        Modifier.weight(1f).padding(start = 10.dp), maxLines = 2)
                    if (entry == null) TextButton(onClick = { update(record.copy(observationRevision = null)) }) {
                        Text("Відв’язати")
                    }
                }
            }
            if (draft.reply != null) ReplyBar(draft, actions, { persist(it) })
            if (restored != null && !typing && draft.reply == null) {
                Text("Чернетку відновлено", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium)
            }
            if (!typing || titleFocused) {
                if (!typing) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(modifier = Modifier.weight(1f), onClick = {
                            pickDateTime(context, record.occurredAt, future = false) { update(record.copy(occurredAt = it)) }
                        }) { Text("◷  ${formatDate(record.occurredAt)}") }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            EntryTags(record.tags.orEmpty(), popular, icons, { update(record.copy(tags = it)) }) { next ->
                                val changes = (next.keys + data.journalTagIcons.keys)
                                    .filter { next[it] != data.journalTagIcons[it] }.associateWith { next[it] }
                                update(record, changes)
                            }
                        }
                    }
                    if (challengeTitle != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Виклик · $challengeTitle", Modifier.weight(1f).padding(start = 16.dp), maxLines = 1)
                        if (entry == null) TextButton(onClick = { update(record.copy(challengeId = null)) }) {
                            Text("Відв’язати")
                        }
                    }
                }
                TextField(
                    record.title, { update(record.copy(title = it)) },
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp).onFocusChanged { titleFocused = it.isFocused },
                    singleLine = true, placeholder = { Text("Назва (необовʼязково)") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                )
            }
            MarkdownInput(
                record.markdown, { persist(draft.type(it)) },
                Modifier.fillMaxWidth().weight(1f), suggestions = popular, fillHeight = true,
                initialPosition = target, positioned = { target = null },
                semanticChange = { persist(draft.apply(it, entry), explicit = true) },
                journalPreview = preview, journalSyntax = record.syntaxVersion, togglePreview = {
                    focus.clearFocus()
                    preview = !preview
                },
            )
        }
    }
}
