package app.john.clinical.ui.journal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ui.markdown.accentColor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JournalFilters(
    entries: List<JournalEntry>, filter: JournalFilter, interactive: Boolean? = null, toggle: () -> Unit = {}, update: (JournalFilter) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val count = remember(entries) { entries.count { it.needsReview } }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (interactive != null) FilterChip(interactive,toggle,label = {
            Text(if (interactive) "✓ Інтерактивний" else "Інтерактивний")
        })
        if (filter.active) TextButton(onClick = { update(JournalFilter()) }) { Text("Скинути") }
        FilterChip(filter.review, { update(filter.copy(review = !filter.review)) },
            label = { Text("До опрацювання · $count") })
        val labels = JournalSyntax.tools.filter { it.id in filter.types }.map { it.label } +
            listOfNotNull(filter.tag?.let { "#$it" })
        FilterChip(labels.isNotEmpty(), { open = true },
            label = { Text(labels.joinToString(" · ").ifEmpty { "Типи й теги" }) })
    }
    if (open) {
        val tags = remember(entries) { entries.flatMap { it.allTags() }.distinct().sorted() }
        AlertDialog(onDismissRequest = { open = false }, title = { Text("Фільтри журналу") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Будь-який із типів", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (type in JournalSyntax.tools) {
                            val checked = type.id in filter.types
                            FilterChip(checked, {
                                update(filter.copy(types = if (checked) filter.types - type.id else filter.types + type.id))
                            }, label = { Text(type.label, color = MaterialTheme.colorScheme.accentColor(type)) })
                        }
                    }
                    if (tags.isNotEmpty()) {
                        Text("Тег запису", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (tag in tags) {
                                FilterChip(filter.tag == tag, {
                                    update(filter.copy(tag = tag.takeUnless { it == filter.tag }))
                                }, label = { Text("#$tag") })
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Готово") } },
            dismissButton = { TextButton(onClick = { update(JournalFilter()) }) { Text("Скинути") } },
        )
    }
}
