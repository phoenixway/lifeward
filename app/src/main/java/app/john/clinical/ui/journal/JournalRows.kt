package app.john.clinical.ui.journal

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ui.markdown.MarkdownPreview
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import app.john.clinical.ui.components.formatDate
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.journalRows(
    entries: List<JournalEntry>,
    icons: Map<String, String>,
    challengeTitle: (JournalEntry) -> String?,
    open: JournalActions,
    copy: (JournalEntry) -> Unit,
    groups: Map<LocalDate, List<JournalMoment>> = journalTimeline(entries),
    stickyDates: Boolean = false,
    fragments: Map<String, List<Int>> = emptyMap(),
    interactive: InteractiveJournal? = null,
    selectedIds: Set<String> = emptySet(),
    toggleSelection: ((String) -> Unit)? = null,
) {
    val zone = ZoneId.systemDefault()
    val currentYear = LocalDate.now(zone).year
    groups.forEach { (date, dayEntries) ->
        val dateKey = "journal-date-$date"
        if (stickyDates) stickyHeader(key = dateKey) {
            val colors = MaterialTheme.colorScheme
            Surface(Modifier.fillMaxWidth(), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
                Text(
                    date.format(if (date.year == currentYear) dayHeading else dayHeadingWithYear)
                        .replaceFirstChar { it.titlecase() },
                    Modifier.semantics { heading() }.padding(horizontal = 14.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else item(dateKey) {
            Text(
                date.format(if (date.year == currentYear) journalDate else journalDateWithYear),
                Modifier.padding(start = if (toggleSelection == null) 0.dp else 6.dp, top = 10.dp, bottom = 4.dp)
                    .semantics { heading() },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(dayEntries.size, key = { dayEntries[it].key }) { position ->
            val moment = dayEntries[position]
            val event = moment.event
            if (moment.readings.isNotEmpty()) {
                ObservationRow(open, moment.readings)
            } else if (event != null) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    val owner = open.index.subjects.challenge(event.subject)
                    Text("Виконано · " + owner?.title.orEmpty(), style = MaterialTheme.typography.labelMedium)
                    if (event.occurredAt == null) Text("Зареєстровано " + formatDate(event.recordedAt))
                    SubjectButton(open, event.subject)
                    HorizontalDivider()
                }
            } else {
                val entry = requireNotNull(moment.entry)
                JournalRow(
                    entry, icons, Instant.ofEpochMilli(entry.occurredAt).atZone(zone).format(journalTime),
                    challengeTitle(entry), { open.edit(entry.id) }, { copy(entry) },
                    interactive = interactive, actions = open, fragments = fragments[entry.id].orEmpty(),
                    isSelected = entry.id in selectedIds, selecting = selectedIds.isNotEmpty(),
                    toggleSelection = toggleSelection?.let { toggle -> { toggle(entry.id) } },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JournalRow(
    entry: JournalEntry,
    icons: Map<String, String>,
    time: String,
    challengeTitle: String?,
    open: () -> Unit,
    copy: () -> Unit,
    actions: JournalActions,
    fragments: List<Int>,
    interactive: InteractiveJournal?,
    isSelected: Boolean,
    selecting: Boolean,
    toggleSelection: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable(fragments) { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var recognize by rememberSaveable(entry.id) { mutableStateOf(false) }
    if (recognize) RecognitionPage(actions, listOf(entry)) { recognize = false }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    if (confirmingDelete) {
        DeleteJournalDialog({ confirmingDelete = false }) { keep ->
            confirmingDelete = false
            actions.delete(entry, keep)
        }
    }
    val rowGesture = if (toggleSelection == null) Modifier else Modifier
        .semantics { selected = isSelected }
        .combinedClickable(
            onClickLabel = if (selecting) "Змінити вибір" else "Відкрити запис",
            onLongClickLabel = "Вибрати запис",
            onClick = if (selecting) toggleSelection else open,
            onLongClick = toggleSelection,
        )
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).then(rowGesture)
            .background(
                if (isSelected) colors.primaryContainer else Color.Transparent,
                MaterialTheme.shapes.small,
            ).padding(horizontal = if (toggleSelection == null) 0.dp else 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (interactive != null && interactive.active) {
                interactive.Header(entry,time)
            } else if (toggleSelection == null) {
                TextButton(onClick = open, contentPadding = PaddingValues(end = 8.dp)) {
                    Text(time, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Text(
                    time, Modifier.padding(end = 8.dp), color = colors.primary,
                    fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (challengeTitle != null) {
                Surface(
                    Modifier.weight(1f, fill = false), shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        challengeTitle, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (selecting) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (isSelected) Icon(Icons.Default.Check, null, tint = colors.primary)
                }
            } else {
                if (interactive == null) TextButton(onClick = { actions.blocks(entry.id, fragments.firstOrNull()) },
                    contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("Блоки" + if (entry.reviewBlocks.isNullOrEmpty()) "" else " · ${entry.reviewBlocks.size} ⚑")
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, "Дії із записом")
                    }
                    DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = {
                            Text(if (entry.reviewEntry) "Зняти позначку із запису" else "Запис до опрацювання")
                        }, onClick = {
                            menuOpen = false
                            actions.mark(entry, !entry.reviewEntry, null)
                        })
                        DropdownMenuItem(text = { Text(BlockOperation.RECOGNIZE.title) },
                            onClick = { menuOpen = false; recognize = true })
                        DropdownMenuItem(text = { Text("Редагувати") }, onClick = { menuOpen = false; open() })
                        DropdownMenuItem(text = { Text("Копіювати Markdown") }, onClick = { menuOpen = false; copy() })
                        DropdownMenuItem(text = { Text("Видалити") }, onClick = { menuOpen = false; confirmingDelete = true })
                    }
                }
            }
        }
        if (entry.reviewEntry) {
            Text(if (entry.reviewMoved) "До опрацювання · Після правки позначений блок не вдалося визначити. Перевірте запис."
                else "До опрацювання", color = colors.tertiary, style = MaterialTheme.typography.labelMedium)
        }
        val labels = entry.tags.orEmpty().map { "#$it" }
        val symbols = entry.allTags().mapNotNull { icons[it] }.distinct()
        if (labels.isNotEmpty() || symbols.isNotEmpty()) {
            Text((symbols + labels).joinToString("  "), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium)
        }
        if (entry.title.isNotBlank()) {
            Text(
                entry.title,
                Modifier.fillMaxWidth()
                    .then(if (interactive?.active == true) Modifier.clickable { interactive.whole(entry) } else if (toggleSelection == null) Modifier.clickable(onClick = open) else Modifier)
                    .padding(bottom = 5.dp),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            )
        }
        if (!selecting) {
            StructuredIndicator(actions, actions.observationIndex.byEntry[entry.id].orEmpty())
            entry.observationRevision?.let { revision ->
                actions.observationIndex.revisions[revision]?.let { session ->
                    var details by remember { mutableStateOf(false) }
                    val quote = session.history.single { it.operation == revision }
                    TextButton(onClick = { details = true }) {
                        val label = if (quote == session.current) "Спостереження" else "Попередня версія"
                        Text(label + " · " + session.summary(actions.index.data.catalog, quote), maxLines = 2)
                    }
                    if (details) ObservationHub(actions, initial = session.id) { details = false }
                }
            }
        }
        if (!selecting) SubjectLinks(actions, actions.index.subjects.byEntry[entry.id].orEmpty().filter {
            expanded || fragments.isEmpty() || actions.index.block(entry.caseId, it.quote.ref)?.order in fragments
        })
        if (!selecting && interactive == null) EntryLinks(entry, actions, if (expanded) emptyList() else fragments)
        if (interactive != null) interactive.Body(entry,if (expanded) emptyList() else fragments) else MarkdownPreview(
            entry.markdown, Modifier.fillMaxWidth(), highlightTags = true,
            interactive = !selecting, journalSyntax = entry.syntaxVersion,
            visibleBlocks = if (expanded) emptyList() else fragments,
        )
        if (fragments.isNotEmpty() && !selecting) {
            TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                Text(if (expanded) "Лише збіги" else "Показати весь запис")
            }
        }
        HorizontalDivider(Modifier.padding(top = 14.dp))
    }
}

private val dayHeading = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.forLanguageTag("uk-UA"))
private val dayHeadingWithYear = DateTimeFormatter.ofPattern("EEEE, d MMMM uuuu", Locale.forLanguageTag("uk-UA"))
private val journalDate = DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("uk-UA"))
private val journalDateWithYear = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("uk-UA"))
private val journalTime = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun DeleteJournalDialog(dismiss: () -> Unit, delete: (Boolean) -> Unit) {
    var keep by rememberSaveable { mutableStateOf(false) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Видалити запис?") },
        text = {
            Column {
                Text("Запис і його чернетку буде видалено. За замовчуванням також видаляються його зв’язки й цитати у відповідях та спостереженнях. Структуровані значення залишаться в історії кейсу.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(keep, { keep = it })
                    Text("Зберегти історичні цитати в інших записах, спостереженнях і чернетках")
                }
            }
        }, confirmButton = {
            TextButton(onClick = { delete(keep) }) { Text("Видалити", color = MaterialTheme.colorScheme.error) }
        }, dismissButton = { TextButton(onClick = dismiss) { Text("Скасувати") } })
}

@Composable
private fun EntryLinks(entry: JournalEntry, actions: JournalActions, fragments: List<Int>) {
    val index = actions.index
    val refs = index.byEntry[entry.id] ?: return
    val visible = remember(entry, refs, fragments) {
        val filter = fragments.toSet()
        refs.filter { filter.isEmpty() || index.block(entry.caseId, it)?.order in filter }
            .sortedBy { index.block(entry.caseId, it)?.order ?: Int.MAX_VALUE }
    }
    var more by rememberSaveable { mutableStateOf(false) }
    for (ref in visible.take(if (more) visible.size else 1)) {
        val links = index.adjacent[ref].orEmpty()
        val local = links.first().here
        val quote = links.firstOrNull { it.outgoing } ?: links.first()
        val remote = quote.other
        val state = index.state(entry.caseId, remote)
        val localBlock = index.block(entry.caseId, ref)
        val label = localBlock?.let { it.block.type.label + " · " + (it.order + 1) } ?: "Історична цитата"
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { actions.jump(remote) }.padding(8.dp)) {
                    Text("$label · ${quote.label} · ${remote.caption}", style = MaterialTheme.typography.labelSmall)
                    Text(remote.content, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                    if (state != QuoteState.CURRENT) Text(state.label, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary)
                }
                TextButton(onClick = { actions.history(local) }) { Text("Історія · ${links.size}") }
            }
        }
    }
    if (visible.size > 1) TextButton(onClick = { more = !more }) {
        Text(if (more) "Згорнути" else "Ще блоків зі зв’язками · ${visible.size - 1}")
    }
}

internal data class JournalMoment(
    val time: Long, val entry: JournalEntry? = null, val event: Execution? = null,
    val readings: List<ObservationSession> = emptyList(),
) {
    val key get() = when {
        entry != null -> "journal-entry-" + entry.id
        event != null -> "execution-" + event.id
        else -> "measurement-" + readings.first().id
    }
}

internal fun journalTimeline(
    entries: List<JournalEntry>, executions: List<Execution> = emptyList(),
    measurements: List<ObservationSession> = emptyList(), zone: ZoneId = ZoneId.systemDefault(),
): Map<LocalDate, List<JournalMoment>> {
    val readings = measurements.groupBy { it.series ?: it.id }.values
    val timeline = (entries.map { JournalMoment(it.occurredAt, entry = it) } +
        executions.map { JournalMoment(it.timestamp, event = it) } +
        readings.map { JournalMoment(it.first().timestamp, readings = it) }).sortedByDescending { it.time }
    return timeline.groupBy { Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate() }
}
