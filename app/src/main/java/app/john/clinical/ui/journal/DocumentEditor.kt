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
import app.john.clinical.data.draftJson
import app.john.clinical.data.draftKey
import app.john.clinical.ui.markdown.MarkdownInput
import app.john.clinical.ui.markdown.MarkdownPreview

@Composable
internal fun DocumentAccess(actions: JournalActions, subject: Subject) {
    var open by rememberSaveable { mutableStateOf(false) }
    val data = actions.index.data
    val history = data.domain.versions.filter { it.subject == subject }
    val ids = history.mapTo(hashSetOf()) { it.id }
    val lastReview = data.domain.reviews.lastOrNull { it.versionId in ids }
    val label = listOfNotNull(history.lastOrNull()?.changedAt?.let { "Змінено " + formatDate(it) },
        lastReview?.let { "Звірено " + formatDate(it.reviewedAt) })
    if (label.isNotEmpty()) Text(label.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
    TextButton(onClick = { open = true }) { Text("Редагувати · Джерела, звірка та історія") }
    if (open) DocumentEditor(actions, subject, emptyList()) { open = false }
}

@Composable
internal fun DocumentEditor(actions: JournalActions, subject: Subject, selected: List<BlockSnapshot>, close: () -> Unit) {
    val data = actions.index.data
    val key = subject.draftKey()
    val prefs = LocalContext.current.getSharedPreferences("journal-drafts", 0)
    val original = remember { data.document(subject, selected) }
    val restored = remember {
        prefs.getString(key, null)?.let { draftJson.fromJson(it, DocumentDraft::class.java) }
            ?.takeIf { it.subject == subject && data.domain.reviews.none { review -> review.id == it.id } }
    }
    var draft by remember { mutableStateOf(restored ?: original) }
    var history by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    val current = remember(data, draft.sources, draft.versionId, draft.invalidated, draft.id) { draft.current(data) }
    val index = actions.index.subjects
    val title = listOfNotNull(index.cases.getValue(subject.caseId).patient,
        index.challenge(subject)?.title).joinToString(" · ")
    fun persist(next: DocumentDraft) {
        prefs.edit().putString(key, draftJson.toJson(next)).apply()
        draft = next
    }
    LaunchedEffect(Unit) { if (restored == null && selected.isNotEmpty()) persist(original) }
    fun finish() {
        prefs.edit().remove(key).apply()
        close()
    }
    fun save(review: Boolean) {
        val saving = draft
        actions.submit({ if (draft == saving) finish() }) { saving.commit(it, review) }
    }
    JournalPage(subject.kind.label, close) {
        Text(title, Modifier.padding(horizontal = 12.dp), maxLines = 1)
        Row {
            TextButton(onClick = { history = true }) { Text("Історія") }
            TextButton(onClick = { picking = true }) { Text("+ Джерело") }
            TextButton(onClick = { preview = !preview }) { Text(if (preview) "Редагувати" else "Перегляд") }
        }
        if (restored != null) Text("Чернетку відновлено", Modifier.padding(horizontal = 12.dp),
            style = MaterialTheme.typography.labelSmall)
        if (selected.any { q -> draft.sources.none { it.ref == q.ref } }) {
            TextButton(onClick = { persist(draft.copy(sources = (draft.sources + selected).distinctBy { it.ref })) }) {
                Text("Додати вибрані джерела до чернетки")
            }
        }
        SourceList(actions, draft.sources) { fragment ->
            persist(draft.copy(text = listOf(draft.text, fragment).filter { it.isNotEmpty() }.joinToString("\n")))
            preview = false
        }
        if (!current) {
            Text("Джерело або документ змінився. Перевірте чинний текст в історії.",
                Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = {
                persist(data.document(subject, selected.filter {
                    actions.index.state(subject.caseId, it) == QuoteState.CURRENT
                }).copy(text = draft.text))
            }) { Text("Залишити мій текст і звірити з поточною версією") }
        }
        val area = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)
        if (preview) MarkdownPreview(draft.text, area.verticalScroll(rememberScrollState()))
        else MarkdownInput(draft.text, { persist(draft.copy(text = it)) }, area, fillHeight = true)
        var more by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Box {
                TextButton(onClick = { more = true }) { Text("Ще ▾") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem(text = { Text("Повернутися пізніше") }, onClick = close)
                    if (draft.sources.isNotEmpty()) DropdownMenuItem(enabled = current, text = { Text("До опрацювання й вийти") },
                        onClick = {
                            actions.submit(close) { ws ->
                                ws.requireSources(subject.caseId, draft.sources)
                                draft.sources.groupBy { it.ref.entryId }.entries.fold(ws) { acc, (id, sources) ->
                                    val entry = actions.index.entries.getValue(id)
                                    acc.reviewJournalEntry(entry, true, sources.mapTo(hashSetOf()) {
                                        requireNotNull(actions.index.block(subject.caseId, it.ref)).order
                                    })
                                }
                            }
                        })
                    if (draft.sources.isNotEmpty()) DropdownMenuItem(text = { Text("Прибрати джерела") },
                        onClick = { persist(draft.copy(sources = emptyList())); more = false })
                    DropdownMenuItem(text = { Text("Відкинути чернетку") }, onClick = { finish() })
                }
            }
            val unchanged = draft.text == draft.original
            val missing = selected.any { q -> draft.sources.none { it.ref == q.ref } }
            Button(enabled = current && !missing, onClick = { save(unchanged) }) {
                Text(if (unchanged) "Враховано без змін" else "Оновити")
            }
        }
        if (picking) BlockPicker(actions, draft.sources.mapTo(hashSetOf()) { it.ref }, { picking = false }) {
            persist(draft.copy(sources = draft.sources + it))
            picking = false
        }
        if (history) DocumentHistory(actions, subject) { history = false }
    }
}

@Composable
private fun DocumentHistory(actions: JournalActions, subject: Subject, close: () -> Unit) {
    val data = actions.index.data
    val history = data.domain.versions.filter { it.subject == subject }
    val materials = actions.index.subjects.bySubject[subject].orEmpty().groupBy { it.eventId }
    val reviews = data.domain.reviews.groupBy { it.versionId }
    JournalPage("Історія · " + subject.kind.label, close) {
        LazyColumn(contentPadding = PaddingValues(12.dp)) {
            if (history.isEmpty()) item { Text("Початковий текст · дата невідома\n" + data.body(subject)) }
            for (version in history.asReversed()) {
                item {
                    Text(version.changedAt?.let { "Змінено " + formatDate(it) } ?: "Початковий текст · дата невідома",
                        style = MaterialTheme.typography.titleSmall)
                    Text(version.body)
                    SourceList(actions, materials[version.id].orEmpty().map { it.quote })
                }
                items(reviews[version.id].orEmpty().asReversed()) { review ->
                    val quotes = materials[review.id].orEmpty().map { it.quote }
                    Text("Звірено " + formatDate(review.reviewedAt) + " · Враховано джерел · " + quotes.size)
                    SourceList(actions, quotes)
                }
                item { HorizontalDivider(Modifier.padding(vertical = 10.dp)) }
            }
        }
    }
}
