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
import app.john.clinical.ui.components.Confirm
import app.john.clinical.ui.components.EditorTopBar
import app.john.clinical.data.JournalDraft
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.*
import app.john.clinical.ui.components.formatDate
import app.john.clinical.ui.components.pickDateTime
import app.john.clinical.ui.markdown.MarkdownInput
import java.util.UUID

@Composable
internal fun JournalEditorHost(
    data: Workspace,
    caseId: String,
    change: ChangeWorkspace,
    modifier: Modifier,
    challenge: ClinicalChallenge? = null,
    content: @Composable (openEntry: (String) -> Unit, addEntry: () -> Unit) -> Unit,
) {
    var openedId by rememberSaveable(caseId, challenge?.id) { mutableStateOf<String?>(null) }
    val contentState = rememberSaveableStateHolder()
    val context = LocalContext.current
    val drafts = remember { context.getSharedPreferences("journal-drafts", android.content.Context.MODE_PRIVATE) }
    val newKey = "new/$caseId/${challenge?.id.orEmpty()}"
    val id = openedId
    if (id == null) {
        contentState.SaveableStateProvider("journal-parent") {
            content({ openedId = it }, {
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
            entry?.copy(blockIds = null) ?: JournalEntry(
                id, caseId, restored?.entry?.occurredAt ?: System.currentTimeMillis(), "", "", challenge?.id,
                syntaxVersion = restored?.entry?.syntaxVersion ?: JournalSyntax.CURRENT,
            )
        }
        var record by remember { mutableStateOf(restored?.entry ?: original) }
        var iconChanges by remember { mutableStateOf(restored?.iconChanges.orEmpty()) }
        val icons = remember(data.journalTagIcons, iconChanges) {
            data.journalTagIcons.toMutableMap().apply {
                iconChanges.forEach { (tag, icon) -> if (icon == null) remove(tag) else put(tag, icon) }
            }
        }
        val changed = record != original || icons != data.journalTagIcons
        fun clearDraft() {
            val edit = drafts.edit().remove(draftKey)
            if (drafts.getString(newKey, null) == id) edit.remove(newKey)
            edit.apply()
        }
        fun update(next: JournalEntry, changes: Map<String, String?> = iconChanges) {
            record = next
            iconChanges = changes
            if (next == original && changes.isEmpty()) {
                clearDraft()
                return
            }
            val edit = drafts.edit().putString(draftKey, JournalDraft(next, changes).encode())
            if (entry == null) edit.putString(newKey, id)
            edit.apply()
        }
        val close = { if (openedId == id) openedId = null }
        val finish: () -> Unit = {
            clearDraft()
            close()
        }
        val challengeTitle = if (entry == null) challenge?.title else data.journalChallengeTitle(entry)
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
                text = { Text("Щоб продовжити, знову відкрийте цей запис або натисніть «Новий запис» там, де його створили.") },
                confirmButton = { TextButton(onClick = close) { Text("Залишити") } },
                dismissButton = { TextButton(onClick = finish) { Text("Відкинути") } },
            )
        }
        if (deleting) {
            Confirm("Видалити запис?", "Запис і його чернетку буде видалено.", "Видалити", { deleting = false }) {
                deleting = false
                change({ it.deleteJournalEntry(caseId, id) }, finish)
            }
        }
        Column(modifier.imePadding()) {
            EditorTopBar(if (entry == null) "Новий запис" else "Запис журналу", back) {
                if (entry != null || original.syntaxVersion == JournalSyntax.LEGACY) Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Дії запису", tint = Mint) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
                IconButton(enabled = changed && record.markdown.isNotBlank(), onClick = {
                    val saved = record
                    change({ it.saveJournalEntry(saved).copy(journalTagIcons = icons) }, finish)
                }) {
                    Icon(Icons.Default.Check, "Зберегти", tint = if (changed && record.markdown.isNotBlank()) Mint else Mint.copy(alpha = 0.45f))
                }
            }
            if (restored != null && !typing) {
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
                    if (challengeTitle != null) Text("Виклик · $challengeTitle", Modifier.padding(horizontal = 16.dp), maxLines = 1)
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
                record.markdown, { update(record.copy(markdown = it)) },
                Modifier.fillMaxWidth().weight(1f), suggestions = popular, fillHeight = true,
                journalPreview = preview, journalSyntax = record.syntaxVersion, togglePreview = {
                    focus.clearFocus()
                    preview = !preview
                },
            )
        }
    }
}
