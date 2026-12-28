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
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.Alignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@Composable
internal fun <T> ObservationMenu(title: String, choices: List<T>, label: (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("$title ▾", maxLines = 2) }
        DropdownMenu(open, { open = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = { Text(label(choice)) }, onClick = { open = false; choose(choice) })
            }
        }
    }
}

@Composable
internal fun ObservationText(label: String, value: String, multiline: Boolean = false, edit: (String) -> Unit) {
    OutlinedTextField(value, edit, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = !multiline,
        maxLines = if (multiline) 5 else 1)
}

@Composable
internal fun CatalogSearch(parameters: List<Parameter>, display: @Composable (List<Parameter>) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    val categories = parameters.map { it.category }.filter { it.isNotBlank() }.distinct()
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, label = { Text("Пошук") })
        if (categories.isNotEmpty()) ObservationMenu(category.ifBlank { "Категорія" }, listOf("") + categories,
            { it.ifBlank { "Усі" } }) { category = it }
    }
    display(parameters.filter {
        (category.isEmpty() || it.category == category) &&
            (it.name.contains(query.trim(), true) || it.shortName.contains(query.trim(), true))
    })
}

@Composable
private fun OrderRow(name: String, index: Int, move: (Int) -> Unit, remove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f))
        if (index > 0) TextButton(onClick = { move(index - 1) }) { Text("↑") }
        TextButton(onClick = remove) { Text("Прибрати") }
    }
}

private fun <T> List<T>.move(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }.toList()

@Composable
internal fun DefinitionEditor(catalog: ParameterCatalog, initial: Parameter, close: () -> Unit,
    example: String = "",
    save: (ParameterCatalog) -> Unit) {
    var json by rememberSaveable { mutableStateOf(Json.encodeToString(Parameter.serializer(), initial)) }
    val p = remember(json) { Json.decodeFromString(Parameter.serializer(), json) }
    fun update(next: Parameter) { json = Json.encodeToString(Parameter.serializer(), next) }
    var error by remember { mutableStateOf<String?>(null) }
    val versions = catalog.versions
    JournalPage("Визначення параметра", close) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ObservationText("Назва", p.name) { update(p.copy(name = it)) }
            ObservationText("Коротка назва", p.shortName) { update(p.copy(shortName = it)) }
            ObservationText("Категорія", p.category) { update(p.copy(category = it.trimStart())) }
            ObservationMenu(p.kind.label, ValueKind.entries, { it.label }) {
                if (p.kind != it) update(p.copy(kind = it, parts = emptyList(), options = emptyList(), unit = "",
                    behavior = TemporalBehavior.MEASUREMENT, allowOther = false, recognition = p.recognition?.copy(units = emptyList(), templates = emptyList())))
            }
            if (p.kind.numeric) ObservationText("Одиниця", p.unit) { update(p.copy(unit = it)) }
            if (p.kind != ValueKind.COMPOSITE) ObservationMenu(p.behavior.label, TemporalBehavior.entries.filter {
                it != TemporalBehavior.ACCUMULATION || p.kind.numeric
            }, { it.label }) { update(p.copy(behavior = it)) }
            if (p.kind == ValueKind.BOOLEAN) {
                ObservationText("Ствердження", p.yes) { update(p.copy(yes = it)) }
                ObservationText("Заперечення", p.no) { update(p.copy(no = it)) }
            }
            if (p.kind.choices) {
                for ((i, option) in p.options.withIndex()) {
                    fun replace(next: ParameterOption) = update(p.copy(options = p.options.map {
                        if (it.id == option.id) next else it
                    }))
                    OrderRow("Варіант ${i + 1}", i, { update(p.copy(options = p.options.move(i, it))) }) {
                        update(p.copy(options = p.options - option))
                    }
                    ObservationText("Назва варіанта", option.name) { replace(option.copy(name = it)) }
                    key(option.id) {
                        Synonyms("Синоніми варіанта через ;", option.aliases.orEmpty()) { replace(option.copy(aliases = it)) }
                    }
                    if (p.kind == ValueKind.ORDINAL) {
                        ObservationText("Позначка рівня", option.code) { replace(option.copy(code = it)) }
                        ObservationText("Критерії", option.description, true) { replace(option.copy(description = it)) }
                    }
                }
                TextButton(onClick = { update(p.copy(options = p.options + ParameterOption(""))) }) { Text("+ Варіант") }
                if (p.kind != ValueKind.ORDINAL) FilterChip(p.allowOther, { update(p.copy(allowOther = !p.allowOther)) },
                    label = { Text("Дозволити свій варіант") })
            }
            if (p.kind == ValueKind.COMPOSITE) {
                val ids = p.parts.map { versions.getValue(it.version).id }
                p.parts.forEachIndexed { i, part ->
                    val child = versions.getValue(part.version)
                    OrderRow(child.caption + " · v" + catalog.number(child), i,
                        { update(p.copy(parts = p.parts.move(i, it))) }) { update(p.copy(parts = p.parts - part)) }
                    ObservationText("Ключ для шаблону", part.key.orEmpty()) { name ->
                        update(p.copy(parts = p.parts.map { if (it == part) it.copy(key = name.ifBlank { null }) else it }))
                    }
                    FilterChip(part.required, { update(p.copy(parts = p.parts.map {
                        if (it == part) it.copy(required = !part.required) else it
                    })) }, label = { Text(if (part.required) "Обов’язковий" else "Необов’язковий") })
                    val latest = catalog.latest.getValue(child.id)
                    if (latest != child && latest.kind != ValueKind.COMPOSITE) TextButton(onClick = {
                        update(p.copy(parts = p.parts.map { if (it == part) it.copy(version = latest.version) else it }))
                    }) { Text("Оновити компонент до v" + catalog.number(latest)) }
                }
                Text("Додати компоненти")
                CatalogSearch(catalog.latest.values.filter { it.id != p.id && it.id !in ids &&
                    it.kind != ValueKind.COMPOSITE && catalog.available(it) }) { list ->
                    list.forEach { child ->
                        TextButton(onClick = { update(p.copy(parts = p.parts + Component(child.version, key = generateSequence(1) { it + 1 }.map { "v$it" }.first { k -> p.parts.none { it.key == k } }))) }) {
                            Text("+ " + child.caption)
                        }
                    }
                }
            }
            key(p.kind) { RuleEditor(catalog, p, example, ::update) }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(modifier = Modifier.fillMaxWidth(), onClick = {
            runCatching { catalog.save(p.copy(name = p.name.trim(), category = p.category.trim())) }
                .onSuccess(save).onFailure { error = it.message }
        }) { Text("Зберегти визначення") }
    }
}

@Composable
private fun SetEditor(catalog: ParameterCatalog, initial: ObservationSet, close: () -> Unit, save: (ParameterCatalog) -> Unit) {
    var json by rememberSaveable { mutableStateOf(Json.encodeToString(ObservationSet.serializer(), initial)) }
    val set = remember(json) { Json.decodeFromString(ObservationSet.serializer(), json) }
    fun update(next: ObservationSet) { json = Json.encodeToString(ObservationSet.serializer(), next) }
    JournalPage("Набір спостережень", close) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
            ObservationText("Назва", set.name) { update(set.copy(name = it)) }
            ObservationText("Опис", set.description, true) { update(set.copy(description = it)) }
            FilterChip(set.pinned, { update(set.copy(pinned = !set.pinned)) }, label = { Text("Закріпити") })
            for ((i, id) in set.parameters.withIndex()) {
                val p = catalog.latest.getValue(id)
                OrderRow(p.name + if (!catalog.available(p)) " · архів" else "", i,
                    { update(set.copy(parameters = set.parameters.move(i, it))) }) {
                    update(set.copy(parameters = set.parameters - id))
                }
            }
            CatalogSearch(catalog.latest.values.filter { catalog.available(it) && it.id !in set.parameters }) { list ->
                list.forEach { child ->
                    TextButton(onClick = { update(set.copy(parameters = set.parameters + child.id)) }) { Text("+ " + child.name) }
                }
            }
            if (initial in catalog.presets) {
                TextButton(onClick = { save(catalog.save(set.copy(id = observationId(), name = set.name + " · копія"))) },
                    enabled = set.name.isNotBlank() && set.parameters.isNotEmpty()) { Text("Зберегти як копію") }
                TextButton(onClick = { save(catalog.copy(presets = catalog.presets - initial)) }) { Text("Видалити набір") }
            }
        }
        Button(onClick = { save(catalog.save(set)) }, enabled = set.name.isNotBlank() && set.parameters.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()) { Text("Зберегти набір") }
    }
}

@Composable
internal fun CatalogEditor(actions: JournalActions, close: () -> Unit) {
    val catalog = actions.index.data.catalog
    var parameter by rememberSaveable { mutableStateOf<String?>(null) }
    var preset by rememberSaveable { mutableStateOf<String?>(null) }
    val done = { parameter = null; preset = null }
    fun save(next: ParameterCatalog) = actions.submit(done) { it.copy(catalog = next) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun notify(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                    it.write(catalog.exportConfig())
                }
            } }.onSuccess { notify("Словник і набори експортовано") }.onFailure { notify("Помилка експорту") }
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { catalog.mergeConfig(it.readText()) }
            } }.onSuccess { save(it) }.onFailure { notify("Помилка формату або конфлікт версій") }
        }
    }
    JournalPage("Словник і набори", close) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { parameter = "" }) { Text("+ Параметр") }
            TextButton(onClick = { preset = "" }) { Text("+ Набір") }
            TextButton(onClick = { export.launch("lifeward-parameters.json") }) { Text("Експорт словника") }
            TextButton(onClick = { importFile.launch(arrayOf("application/json", "text/plain")) }) { Text("Імпорт") }
        }
        CatalogSearch(catalog.latest.values.toList()) { list ->
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
                items(catalog.presets) { set ->
                    TextButton(onClick = { preset = set.id }) { Text("Набір · " + set.name) }
                }
                items(list) { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name + " · v" + catalog.number(p), Modifier.weight(1f)
                            .clickable { parameter = p.id }.padding(vertical = 14.dp))
                        val pinned = p.id in catalog.pinned
                        val archived = p.id in catalog.archived
                        TextButton(onClick = { save(catalog.copy(pinned =
                            if (pinned) catalog.pinned - p.id else catalog.pinned + p.id)) }) { Text(if (pinned) "★" else "☆") }
                        TextButton(onClick = { save(catalog.copy(archived =
                            if (archived) catalog.archived - p.id else catalog.archived + p.id)) }) {
                            Text(if (archived) "Відновити" else "В архів")
                        }
                    }
                }
            }
        }
        parameter?.let { DefinitionEditor(catalog, catalog.latest[it] ?: Parameter("", ValueKind.DECIMAL), done, save = ::save) }
        preset?.let { id -> SetEditor(catalog, catalog.presets.find { it.id == id } ?: ObservationSet("", emptyList()), done, ::save) }
    }
}
