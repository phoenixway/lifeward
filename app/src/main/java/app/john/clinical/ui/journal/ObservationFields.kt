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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun observationTime(time: Long): String =
    Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss"))

internal fun ObservationContext.timeLabel(): String = when (precision) {
    TimePrecision.UNKNOWN -> precision.label
    TimePrecision.APPROXIMATE -> "≈ " + observationTime(requireNotNull(observedAt))
    TimePrecision.EXACT -> observationTime(requireNotNull(observedAt))
}

@Composable
internal fun ObservationClock(draft: ObservationDraft, update: (ObservationDraft) -> Unit) {
    val context = LocalContext.current
    val info = draft.context
    val proposed = draft.sources.firstOrNull()?.occurredAt
    fun set(time: Long?, precision: TimePrecision = TimePrecision.EXACT) {
        update(draft.copy(timeConfirmed = true, context = info.copy(observedAt = time, precision = precision)))
    }
    var menu by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { menu = true }) {
            Text((if (!draft.timeConfirmed) "Уточніть · " else "") + info.timeLabel() + " ▾")
        }
        DropdownMenu(menu, { menu = false }) {
            if (proposed != null) DropdownMenuItem(text = { Text("Час запису · " + observationTime(proposed)) },
                onClick = { menu = false; set(proposed) })
            for (minutes in listOf(0, 5, 10, 15, 30, 60)) {
                DropdownMenuItem(text = { Text(if (minutes == 0) "Зараз" else "$minutes хв тому") },
                    onClick = { menu = false; set(ObservationContext.ago(minutes).observedAt) })
            }
            DropdownMenuItem(text = { Text("Дата й час") }, onClick = {
                menu = false
                pickDateTime(context, info.observedAt ?: System.currentTimeMillis(), false) { set(it) }
            })
            if (info.observedAt != null) DropdownMenuItem(
                text = { Text(if (info.precision == TimePrecision.EXACT) "Приблизно в цей час" else "Точно в цей час") },
                onClick = {
                    menu = false
                    set(info.observedAt, if (info.precision == TimePrecision.EXACT) TimePrecision.APPROXIMATE else TimePrecision.EXACT)
                })
            DropdownMenuItem(text = { Text("Час невідомий") }, onClick = { menu = false; set(null, TimePrecision.UNKNOWN) })
        }
    }
}

@Composable
internal fun ObservationMetadata(actions: JournalActions, info: ObservationContext, update: (ObservationContext) -> Unit) {
    val catalog = actions.index.data.catalog
    var tag by rememberSaveable { mutableStateOf("") }
    ObservationMenu("Джерело · " + info.source.label, InformationSource.entries, { it.label }) { update(info.copy(source = it)) }
    ObservationText("Метод", info.method) { update(info.copy(method = it)) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        catalog.contexts.forEach { value ->
            val selected = value in info.tags
            FilterChip(selected, { update(info.copy(tags = if (selected) info.tags - value else info.tags + value)) },
                label = { Text(value) })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(tag, { tag = it }, Modifier.weight(1f), singleLine = true, label = { Text("Нова позначка словника") })
        TextButton(enabled = tag.isNotBlank() && tag.trim() !in catalog.contexts, onClick = {
            val value = tag.trim()
            actions.submit({ tag = "" }) { it.copy(catalog = catalog.copy(contexts = catalog.contexts + value)) }
        }) { Text("Додати") }
    }
    ObservationText("Уточнення контексту", info.comment, true) { update(info.copy(comment = it)) }
    ObservationText("Примітка", info.note, true) { update(info.copy(note = it)) }
}

@Composable
internal fun ObservationInput(field: ObservationField, input: FieldInput, requester: FocusRequester,
    next: FocusRequester?, update: (FieldInput) -> Unit) {
    val p = field.parameter
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val status = input.status
    var menu by remember { mutableStateOf(false) }
    val label = p.caption + if (field.required) " *" else ""
    val details = !p.kind.numeric || status != ValueStatus.VALUE
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (details) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                if (status != ValueStatus.VALUE) Text(status.label, color = MaterialTheme.colorScheme.primary)
            }
        } else {
            val upper = remember { FocusRequester() }
            @Composable
            fun NumberBox(title: String, value: String, target: FocusRequester, following: FocusRequester?,
                modifier: Modifier, edit: (String) -> Unit) {
                OutlinedTextField(value, edit, modifier.focusRequester(target), singleLine = true,
                    label = { Text(title) },
                    keyboardOptions = KeyboardOptions(keyboardType = if (p.kind == ValueKind.INTEGER)
                        KeyboardType.Number else KeyboardType.Decimal,
                        imeAction = if (following != null) ImeAction.Next else ImeAction.Done),
                    keyboardActions = KeyboardActions(onNext = { following?.requestFocus() }, onDone = { focus.clearFocus() }))
            }
            val range = input.modifier == ModifierKind.RANGE
            NumberBox(label, input.text, requester, if (range) upper else next, Modifier.weight(1f)) {
                update(input.copy(text = it))
            }
            if (range) NumberBox("До", input.upper, upper, next, Modifier.weight(1f)) { update(input.copy(upper = it)) }
            ObservationMenu(input.modifier.prefix.ifEmpty { if (range) "–" else "=" }, ModifierKind.entries, { it.label }) {
                update(input.copy(modifier = it, upper = if (it == ModifierKind.RANGE) input.upper else ""))
            }
        }
        Box {
            TextButton(onClick = { menu = true }) { Text("Статус") }
            DropdownMenu(menu, { menu = false }) {
                for (item in ValueStatus.entries) {
                    if (item == ValueStatus.ABSENT && p.kind != ValueKind.MULTI) continue
                    if (item == ValueStatus.OCCURRED && p.behavior != TemporalBehavior.EVENT) continue
                    DropdownMenuItem(text = { Text(if (item == ValueStatus.VALUE) "Очистити" else item.label) },
                        onClick = { menu = false; update(FieldInput(status = item)) })
                }
            }
        }
    }
    if (status != ValueStatus.VALUE) return
    if (p.behavior == TemporalBehavior.EVENT) {
        TextButton(onClick = { update(FieldInput(status = ValueStatus.OCCURRED)) }) { Text("Подія відбулася") }
    }
    when (p.kind) {
        ValueKind.BOOLEAN -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (flag in listOf(true, false)) FilterChip(input.flag == flag,
                { update(input.copy(flag = flag)) }, label = { Text(if (flag) p.yes else p.no) })
        }
        ValueKind.TEXT -> OutlinedTextField(input.text, { update(input.copy(text = it)) },
            Modifier.fillMaxWidth().focusRequester(requester), maxLines = 6)
        ValueKind.ENUM, ValueKind.MULTI, ValueKind.ORDINAL -> {
            for (option in p.options) {
                val selected = option.id in input.options
                FilterChip(selected, {
                    val ids = when {
                        selected -> input.options - option.id
                        p.kind == ValueKind.MULTI -> input.options + option.id
                        else -> listOf(option.id)
                    }
                    update(input.copy(options = ids, text = if (p.kind == ValueKind.MULTI) input.text else ""))
                }, label = { Text(listOf(option.code, option.name, option.description).filter { it.isNotBlank() }.joinToString(" · ")) })
            }
            if (p.allowOther) ObservationText("Інше", input.text) {
                update(input.copy(text = it, options = if (p.kind == ValueKind.MULTI) input.options else emptyList()))
            }
        }
        else -> Unit
    }
    if (p.behavior == TemporalBehavior.INTERVAL) {
        TextButton(onClick = {
            pickDateTime(context, input.end ?: System.currentTimeMillis(), false) { update(input.copy(end = it)) }
        }) { Text(input.end?.let { "Завершено · " + observationTime(it) } ?: "Завершення не вказано · Вибрати час") }
        if (input.end != null) TextButton(onClick = { update(input.copy(end = null)) }) { Text("Прибрати завершення") }
    }
}
