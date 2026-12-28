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
import app.john.clinical.model.JournalEntry
import app.john.clinical.model.allTags
import app.john.clinical.ui.components.Confirm
import app.john.clinical.ui.markdown.MarkdownPreview
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.journalRows(
    entries: List<JournalEntry>,
    icons: Map<String, String>,
    challengeTitle: (JournalEntry) -> String?,
    open: JournalActions,
    copy: (JournalEntry) -> Unit,
    delete: (String) -> Unit,
    stickyDates: Boolean = false,
    fragments: Map<String, List<Int>> = emptyMap(),
    selectedIds: Set<String> = emptySet(),
    toggleSelection: ((String) -> Unit)? = null,
) {
    val zone = ZoneId.systemDefault()
    val currentYear = LocalDate.now(zone).year
    val groups = entries.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }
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
        dayEntries.forEach { entry ->
            item("journal-entry-${entry.id}") {
                JournalRow(
                    entry, icons, Instant.ofEpochMilli(entry.occurredAt).atZone(zone).format(journalTime),
                    challengeTitle(entry), { open.edit(entry.id) }, { copy(entry) }, { delete(entry.id) },
                    actions = open, fragments = fragments[entry.id].orEmpty(),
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
    delete: () -> Unit,
    actions: JournalActions,
    fragments: List<Int>,
    isSelected: Boolean,
    selecting: Boolean,
    toggleSelection: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable(fragments) { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    if (confirmingDelete) {
        Confirm("Видалити запис?", "Запис буде видалено з журналу.", "Видалити", { confirmingDelete = false }) {
            confirmingDelete = false
            delete()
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
            if (toggleSelection == null) {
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
                TextButton(onClick = { actions.blocks(entry.id, fragments.firstOrNull()) },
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
                    .then(if (toggleSelection == null) Modifier.clickable(onClick = open) else Modifier)
                    .padding(bottom = 5.dp),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            )
        }
        MarkdownPreview(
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
