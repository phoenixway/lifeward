package app.john.clinical.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.model.journalTag

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagCloud(names: List<String>, query: String, choose: (String) -> Unit) {
    var all by rememberSaveable(query) { mutableStateOf(false) }
    val matches = names.filter { it.startsWith(query, ignoreCase = true) }
    FlowRow(
        Modifier.fillMaxWidth().heightIn(max = 136.dp).verticalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (matches.size > 6 || query.isNotEmpty()) {
            TextButton(onClick = { all = !all }) { Text(if (all) "Підказки" else "Всі теги") }
        }
        val visible = if (all) names else matches.take(6)
        visible.forEach { name ->
            AssistChip(onClick = { choose(name) }, label = { Text("#$name") })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EntryTags(
    tags: List<String>,
    popular: List<String>,
    icons: Map<String, String>,
    update: (List<String>) -> Unit,
    setIcons: (Map<String, String>) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }) {
        Text(if (tags.isEmpty()) "＋ Теги запису" else tags.joinToString("  ") { "${icons[it].orEmpty()}#$it" },
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
    if (!open) return
    var input by rememberSaveable { mutableStateOf("") }
    val name = input.trim().removePrefix("#").lowercase()
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Теги запису") },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Готово") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("Знайти або створити тег") })
                TextButton(
                    enabled = journalTag.matches("#$name") && name !in tags,
                    onClick = {
                        update(tags + name)
                        input = ""
                    },
                ) { Text("Додати #$name") }
                TagCloud((popular + icons.keys).distinct() - tags.toSet(), name) {
                    update(tags + it)
                    input = ""
                }
                tags.forEach { tag ->
                    TextButton(onClick = { update(tags - tag) }) { Text("#$tag   × Видалити з запису") }
                    FlowRow {
                        listOf("❓", "❗", "💡", "🩺", "💊", "📌", "⭐", "✅", "♥", "—").forEach { icon ->
                            FilterChip(
                                selected = (icons[tag] ?: "—") == icon,
                                onClick = { setIcons(if (icon == "—") icons - tag else icons + (tag to icon)) },
                                label = { Text(icon) },
                            )
                        }
                    }
                }
            }
        },
    )
}
