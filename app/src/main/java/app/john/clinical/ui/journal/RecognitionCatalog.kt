package app.john.clinical.ui.journal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun Synonyms(label: String, values: List<String>, update: (List<String>) -> Unit) {
    var raw by remember { mutableStateOf(values.joinToString("; ")) }
    ObservationText(label, raw) {
        raw = it
        update(it.split(';').map(String::trim).filter(String::isNotBlank).distinct())
    }
}

internal fun ObservationDraft.preview(catalog: ParameterCatalog) =
    catalog.versions.fields(roots).joinToString(" · ") { field ->
        val p = field.parameter
        val value = runCatching { inputs[field.key]?.value(p)?.display(p) }.getOrNull()
        p.shortName.ifBlank { p.name } + " " + (value ?: "…")
    }

@Composable
internal fun RuleEditor(catalog: ParameterCatalog, p: Parameter, example: String, update: (Parameter) -> Unit) {
    val rules = p.recognition ?: RecognitionRules()
    var expanded by remember { mutableStateOf(example.isNotBlank()) }
    TextButton(onClick = { expanded = !expanded }) { Text("Розпізнавання · синоніми й шаблони") }
    if (!expanded) return
    fun set(next: RecognitionRules) = update(p.copy(recognition = next))
    FilterChip(!rules.disabled, { set(rules.copy(disabled = !rules.disabled)) }, label = { Text("Шукати в журналі") })
    Synonyms("Синоніми через ;", rules.aliases) { set(rules.copy(aliases = it)) }
    if (p.kind.numeric) Synonyms("Позначення цієї одиниці через ;", rules.units) { set(rules.copy(units = it)) }
    if (p.kind == ValueKind.BOOLEAN) {
        Synonyms("Синоніми «" + p.yes + "»", rules.yes) { set(rules.copy(yes = it)) }
        Synonyms("Синоніми «" + p.no + "»", rules.no) { set(rules.copy(no = it)) }
    }
    val clashes = remember(p, catalog) {
        val names = p.names().toSet()
        catalog.latest.values.filter { it.id != p.id && it.names().any(names::contains) }
    }
    if (clashes.isNotEmpty()) Text("Спільні назви з " + clashes.joinToString { it.name } +
        ". Збіги потребуватимуть вибору.", color = MaterialTheme.colorScheme.error)
    if (p.choiceWords().values.any { it.size > 1 }) Text("Спільні синоніми варіантів",
        color = MaterialTheme.colorScheme.error)
    var templates by remember { mutableStateOf(rules.templates.joinToString("\n")) }
    val keys = if (p.parts.isEmpty()) "{value}" else p.parts.joinToString(" ") { "{" + (it.key ?: "ключ") + "}" }
    Text("Один шаблон на рядок · $keys", style = MaterialTheme.typography.bodySmall)
    ObservationText("Шаблони", templates, true) { text ->
        templates = text
        set(rules.copy(templates = text.lines().map(String::trim).filter(String::isNotBlank).distinct()))
    }
    if (runCatching { p.compileRules(catalog.versions).any { it.bare } }.getOrDefault(false))
        Text("Без префікса потрібна окрема перевірка")
    var sample by remember { mutableStateOf(example) }
    var result by remember(p, sample) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    ObservationText("Приклад · не зберігається", sample, true) { sample = it }
    TextButton(enabled = sample.isNotBlank(), onClick = {
        scope.launch {
            result = withContext(Dispatchers.Default) {
                runCatching {
                    val test = catalog.save(p)
                    val hits = test.recognizer.recognize(JournalEntry("test", "test", 0, "", sample)).candidates
                    hits.take(20).joinToString("\n") { c -> c.alternatives.joinToString(" або ") { option ->
                        option.rule + " → " + c.draft(option).preview(test) + " " + option.warning.orEmpty()
                    } }.ifBlank { "Немає збігів" }
                }.getOrElse { it.message ?: "Перевірте шаблон" }
            }
        }
    }) { Text("Перевірити без збереження") }
    if (result.isNotBlank()) Text(result)
}

// A suggestion only. Save via the normal versioned editor after reviewing the preview.
@Composable
internal fun LearnRule(actions: JournalActions, draft: ObservationDraft) {
    if (draft.sources.size != 1 || draft.roots.size != 1 || draft.editing != null) return
    val catalog = actions.index.data.catalog
    val p = catalog.versions.getValue(draft.roots.first())
    if (catalog.latest[p.id] != p) return
    val example = draft.sources.single().content.take(512)
    val prefix = remember(example) {
        Regex("""^\s*([\p{L}’'ʼ]{2,24})\s*[:=]?\s*(?=[+−~≈0-9-])""")
            .find(example)?.groupValues?.get(1)
    }
    var open by remember { mutableStateOf(false) }
    val alias = prefix?.takeUnless { normalizedRule(it) in p.names() }
    TextButton(onClick = { open = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
        Text(alias?.let { "Запропонувати синонім «$it»" } ?: "Налаштувати шаблон за прикладом")
    }
    if (open) {
        val config = p.recognition ?: RecognitionRules()
        val initial = if (alias == null) p else p.copy(recognition = config.copy(aliases = config.aliases + alias))
        DefinitionEditor(catalog, initial, { open = false }, example) { next ->
            actions.submit({ open = false }) { it.copy(catalog = next) }
        }
    }
}
