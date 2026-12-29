package app.john.clinical.ui.journal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.john.clinical.model.*
import app.john.clinical.ui.components.formatDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.math.MathContext
import androidx.compose.ui.graphics.graphicsLayer

@Composable
internal fun TrendsPage(actions: JournalActions, close: () -> Unit) {
    val data = actions.index.data
    val id = actions.caseId
    val patient = actions.index.subjects.cases.getValue(id).patient
    key(id) {
        JournalPage("$patient · Динаміка", close) {
            val trends by produceState<CaseTrends?>(null, actions.index, id) {
                value = null
                value = withContext(Dispatchers.Default) { CaseTrends(data, id) }
            }
            val index = trends
            if (index == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else TrendsContent(actions, index)
        }
    }
}

private val periods = mapOf(1 to "Година", 6 to "6 год", 24 to "Доба", 168 to "Тиждень", 0 to "Усе")

@Composable
private fun TrendsContent(actions: JournalActions, index: CaseTrends) {
    val catalog = actions.index.data.catalog
    val moments = index.moments
    val prefs = LocalContext.current.getSharedPreferences("trend-views", 0)
    val id = actions.caseId
    var slot by rememberSaveable { mutableIntStateOf(prefs.getInt("$id/slot", 0)) }
    val defaults = remember(index) {
        index.tracks.keys.sortedWith(compareByDescending<String> { it in catalog.pinned }
            .thenByDescending { index.tracks.getValue(it).points.last().at })
    }
    var order by remember(slot, index) {
        val saved = prefs.getString("$id/$slot", null)
        mutableStateOf(saved?.let { runCatching { Json.decodeFromString<List<String>>(it) }.getOrNull() }
            ?.distinct()?.filter { it in catalog.latest }?.ifEmpty { defaults } ?: defaults)
    }
    var settings by rememberSaveable { mutableStateOf(false) }
    var hours by rememberSaveable { mutableIntStateOf(24) }
    var focus by rememberSaveable { mutableStateOf<Long?>(null) }
    var anchor by rememberSaveable { mutableStateOf<Long?>(null) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var executionId by rememberSaveable { mutableStateOf<String?>(null) }
    var eventsOnly by rememberSaveable { mutableStateOf(false) }
    var unknown by rememberSaveable { mutableStateOf(false) }
    val untimed = index.undated.size + index.undatedActions.size
    val last = moments.lastOrNull() ?: 0L
    val cursor = focus?.takeIf { moments.binarySearch(it) >= 0 } ?: last
    val first = moments.firstOrNull() ?: last
    val pinned = anchor?.takeIf { moments.binarySearch(it) >= 0 }
    val duration = hours * 3_600_000L
    var windowEnd by rememberSaveable { mutableStateOf<Long?>(null) }
    val edge = (windowEnd ?: last).coerceIn(first, last)
    val end = if (hours == 0) last else if (cursor in (edge-duration)..edge) edge else cursor
    val start = if (hours == 0) first else maxOf(first, end - duration)
    fun locate(t: Long) {
        focus = t
        if (t !in start..end) windowEnd = minOf(last, t + duration / 2)
    }
    val visibleTimes = remember(index, start, end) {
        val lo = moments.binarySearch(start).let { if (it < 0) -it-1 else it }
        val hi = moments.binarySearch(end).let { if (it < 0) -it-1 else it+1 }
        moments.subList(lo, hi)
    }
    val pos = moments.binarySearch(cursor)
    val a = minOf(cursor, pinned ?: cursor)
    val b = maxOf(cursor, pinned ?: cursor)
    val marks = remember(index, start, end) {
        index.events.filter { it.at in start..end }.distinctBy { it.at to it.execution }
    }
    val events = remember(index, start, end, if (pinned == null) null else a, if (pinned == null) null else b) {
        if (pinned == null) index.events.filter { it.at in start..end } else index.between(a,b)
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(30_000) } }

    var menu by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        Box {
            TextButton(onClick = { menu = true }) { Text("Вигляд ${slot+1} ▾") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Параметри й порядок") }, onClick = { menu = false; settings = true })
                for (n in 0..2) DropdownMenuItem(text = { Text("Вигляд ${n+1}" + if (n == slot) " ✓" else "") },
                    onClick = { slot = n; prefs.edit().putInt("$id/slot", n).apply(); menu = false })
            }
        }
        EffectButton(actions)
        FilterChip(eventsOnly && !unknown, { eventsOnly = !eventsOnly; unknown = false },
            label = { Text(if (eventsOnly && !unknown) "До показників" else "Події · ${events.size}") })
        if (untimed > 0) FilterChip(unknown, { unknown = !unknown }, label = { Text("Без часу · $untimed") })
        if (moments.isNotEmpty()) for ((n, label) in periods) {
            FilterChip(hours == n, {
                hours = n
                windowEnd = if (n == 0 || cursor == last) null else minOf(last, cursor + n * 1_800_000L)
            }, label = { Text(label) })
        }
    }
    if (unknown && untimed > 0) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
            item { Text("Фактичний час невідомий. Ці записи не беруть участі в порівнянні.") }
            items(index.undated) { s ->
                Text("Записано " + observationTime(s.recordedAt) + "\n" + s.summary(catalog),
                    Modifier.fillMaxWidth().clickable { detail = s.id }.padding(vertical = 10.dp))
            }
            items(index.undatedActions) { event ->
                Text("Виконано · " + event.title, Modifier.fillMaxWidth().clickable { executionId = event.id }.padding(vertical = 12.dp))
            }
        }
    } else if (moments.isEmpty()) {
        Text("Поки що немає подій із відомим часом", Modifier.padding(16.dp))
    } else {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(enabled = pos > 0, onClick = { locate(moments[pos-1]) }) { Text("‹") }
            Text(observationTime(cursor), Modifier.padding(top = 13.dp), style = MaterialTheme.typography.labelLarge)
            TextButton(enabled = pos < moments.lastIndex, onClick = { locate(moments[pos+1]) }) { Text("›") }
            TextButton(onClick = { anchor = if (pinned == null) cursor else null }) {
                Text(if (pinned == null) "Порівняти" else "Скасувати A/B")
            }
            TextButton(onClick = { focus = null; windowEnd = null; anchor = null }) { Text("Останнє") }
        }
        if (visibleTimes.size > 1) {
            Slider(value = ((cursor-start).toDouble()/(end-start)).toFloat().coerceIn(0f,1f),
                onValueChange = {
                    val target = start + (it.toDouble()*(end-start)).toLong()
                    focus = index.nearest(target.coerceIn(visibleTimes.first(), visibleTimes.last()))
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics { contentDescription = "Спільний час" })
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            item {
                val title = if (pinned != null) "A " + observationTime(a) + " → B " + observationTime(b) +
                    "\nОстанні відомі на A і B · події після A до B включно"
                else formatDate(start) + " — " + formatDate(end) + " · останні відомі до курсора включно"
                Text(title, style = MaterialTheme.typography.bodySmall)
                if (!eventsOnly) Text("● точне число   ○ інші дані внизу   │ виконання   ┊ подія\nШкали окремі · давність від поточного часу",
                    style = MaterialTheme.typography.labelSmall)
                if (eventsOnly && events.isEmpty()) Text("За цей період подій немає")
                if (!eventsOnly && order.isEmpty()) Text("Виберіть параметри у «Вигляд»")
            }
            if (!eventsOnly) items(order, key = { it }) { parameter ->
                TrendLane(catalog, parameter, index.tracks[parameter], start, end, cursor, pinned, now, marks) { detail = it }
            }
            item { Text("Події · ${events.size}", Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.titleMedium) }
            items(events) { event ->
                HorizontalDivider()
                if (event.executionId != null) TextButton(onClick = { executionId = event.executionId }) { Text("Деталі виконання") }
                Text(observationTime(event.at) + " · " + event.kind + "\n" + event.body,
                    Modifier.fillMaxWidth().clickable { locate(event.at); eventsOnly = false }.padding(vertical = 10.dp))
            }
        }
    }
    if (settings) TrendSettings(catalog, slot, order, defaults, { settings = false }) { selected, ids ->
        prefs.edit().putInt("$id/slot", selected).apply {
            if (ids == null) remove("$id/$selected") else putString("$id/$selected", Json.encodeToString(ids))
        }.apply()
        if (slot == selected) order = ids ?: defaults
        slot = selected
        settings = false
    }
    actions.index.subjects.events[executionId]?.takeIf { it.caseId == id }?.let { event ->
        ExecutionDetails(actions, event) { executionId = null }
    }
    detail?.let { ObservationHub(actions, initial = it) { detail = null } }
}

@Composable
private fun TrendSettings(
    catalog: ParameterCatalog, slot: Int, order: List<String>, defaults: List<String>,
    close: () -> Unit, save: (Int, List<String>?) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(ArrayList(order)) }
    var query by rememberSaveable { mutableStateOf("") }
    val options = catalog.latest.values.filter { it.parts.isEmpty() && it.id !in selected &&
        (it.name.contains(query,true) || it.shortName.contains(query,true)) }
    JournalPage("Параметри · вигляд ${slot+1}", close) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { save(slot, null) }) { Text("Автоматично") }
            TextButton(onClick = { selected = arrayListOf() }) { Text("Очистити") }
            for (preset in catalog.presets) TextButton(onClick = {
                selected = ArrayList(preset.parameters.flatMap { id ->
                    val p = catalog.latest.getValue(id)
                    if (p.parts.isEmpty()) listOf(id) else p.parts.map { catalog.versions.getValue(it.version).id }
                }.distinct())
            }) { Text(preset.name) }
        }
        OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Знайти параметр") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp))
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(10.dp)) {
            if (query.isBlank()) items(selected, key = { it }) { id ->
                val n = selected.indexOf(id)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(catalog.latest.getValue(id).name, Modifier.weight(1f))
                    for (step in listOf(-1, 1)) TextButton(enabled = n+step in selected.indices, onClick = {
                        selected = ArrayList(selected).apply { add(n+step, removeAt(n)) }
                    }) { Text(if (step == -1) "↑" else "↓") }
                    TextButton(onClick = { selected = ArrayList(selected - id) }) { Text("×") }
                }
            }
            items(options) { p ->
                Text("+  " + p.name + if (p.id in defaults) "" else " · немає даних",
                    Modifier.fillMaxWidth().clickable { selected = ArrayList(selected + p.id) }.padding(vertical = 14.dp))
            }
        }
        Button(enabled = selected.isNotEmpty(), onClick = { save(slot, selected.toList()) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { Text("Зберегти · ${selected.size}") }
    }
}

@Composable
private fun TrendLane(
    catalog: ParameterCatalog, id: String, track: ReadingTrack?, start: Long, end: Long, cursor: Long,
    anchor: Long?, now: Long, events: List<TrendEvent>, open: (String) -> Unit,
) {
    val b = maxOf(cursor, anchor ?: cursor)
    val current = track?.through(b).orEmpty()
    val previous = if (anchor != null) track?.through(minOf(anchor,cursor)).orEmpty()
        else current.firstOrNull()?.let { track?.through(it.at, false) }.orEmpty()
    val point = current.singleOrNull()
    val prior = previous.singleOrNull()
    val delta = if (point != null && prior != null) point.difference(prior) else null
    val heading = current.firstOrNull()?.parameter ?: catalog.latest.getValue(id)
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
    Text(heading.name + if (delta == null) "" else "   " + when (delta.signum()) {
        1 -> "↑ +" + delta.toPlainString()
        -1 -> "↓ " + delta.toPlainString()
        else -> "→ 0"
    }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    val groups = if (anchor == null) listOf("Останнє" to current, "Перед цим" to previous)
        else listOf("A" to previous, "B" to current)
    for ((label, rows) in groups) {
        if (rows.isEmpty() && (anchor != null || label == "Останнє")) Text("$label · немає вимірювання")
        if (rows.size > 1) Text("$label · збіг часу (${rows.size})")
        for (r in rows) {
            val age = (now-r.at)/60_000
            val ageText = when {
                r.at > now -> "перевірте годинник"
                age < 60 -> "$age хв тому"
                age < 1440 -> "${age/60} год ${age%60} хв тому"
                else -> "${age/1440} д тому"
            }
            val interval = if (r.parameter.behavior == TemporalBehavior.INTERVAL)
                " → " + (r.row.end?.let(::formatDate) ?: "без завершення") else ""
            Column(Modifier.fillMaxWidth().clickable { open(r.session.id) }.padding(vertical = 5.dp)) {
                Text("$label · " + r.row.value.display(r.parameter) + interval, style = MaterialTheme.typography.bodyMedium)
                Text(r.session.current.context.timeLabel() + " · " + ageText + " · v" + catalog.number(r.parameter),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (anchor != null && point != null && prior?.at == point.at)
        Text("Те саме вимірювання · нових даних немає", style = MaterialTheme.typography.labelSmall)
    if (track != null) key(track, start, end) { TrendPlot(track, start, end, cursor, anchor, events) }
}

@Composable
private fun TrendPlot(track: ReadingTrack, start: Long, end: Long, cursor: Long, anchor: Long?, events: List<TrendEvent>) {
    val count = track.window(start, end).size
    if (count == 0) return
    val preview by produceState<List<ReadingPoint>?>(null, track, start, end) {
        value = null
        value = withContext(Dispatchers.Default) { track.preview(start, end) }
    }
    val samples = preview
    if (samples == null) {
        Spacer(Modifier.height(80.dp))
        return
    }
    val numeric = remember(samples) {
        val version = samples.first().parameter.version
        if (samples.any { it.parameter.version != version }) null else samples.mapNotNull { if (it.session.current.context.precision == TimePrecision.EXACT) it.exact else null }
    }
    val low = remember(numeric) { numeric?.minOrNull() }
    val high = remember(numeric) { numeric?.maxOrNull() }
    val label = when {
        numeric == null -> "Різні версії · лише час"
        low == null || high == null -> "Лише час"
        else -> low.toPlainString() + " … " + high.toPlainString() + " " + samples.first().parameter.unit
    }
    Text(label + " · n=${samples.size}", style = MaterialTheme.typography.labelSmall)
    val paint = MaterialTheme.colorScheme
    val ratios = remember(samples) {
        FloatArray(samples.size) { i ->
            val point = samples[i]
            val value = point.exact
            when {
                low == null || high == null || value == null ||
                    point.session.current.context.precision != TimePrecision.EXACT -> Float.NaN
                low.compareTo(high) == 0 -> 0.5f
                else -> (value-low).divide(high-low, MathContext.DECIMAL64).toFloat()
            }
        }
    }
    // The chart is static while scrubbing. Only redraw the cursor overlay.
    Box(Modifier.fillMaxWidth().height(66.dp).semantics { contentDescription = label }) {
        fun fraction(t: Long) = if (start == end) 0.5f else ((t-start).toDouble()/(end-start)).toFloat()
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            fun x(t: Long) = 4.dp.toPx() + (size.width-8.dp.toPx()) * fraction(t)
            events.forEach {
                drawLine(if (it.execution) paint.tertiary else paint.outlineVariant,
                    Offset(x(it.at),0f), Offset(x(it.at),size.height),
                    if (it.execution) 2.dp.toPx() else 1.dp.toPx())
            }
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
            samples.forEachIndexed { i, point ->
                val ratio = ratios[i]
                if (ratio.isNaN()) drawCircle(paint.secondary, 3.dp.toPx(), Offset(x(point.at),60.dp.toPx()), style = stroke)
                else drawCircle(paint.primary, 3.dp.toPx(), Offset(x(point.at),(48-42*ratio).dp.toPx()))
            }
        }
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            fun mark(time: Long, color: androidx.compose.ui.graphics.Color) {
                val x = 4.dp.toPx() + (size.width-8.dp.toPx()) * fraction(time)
                drawLine(color, Offset(x,0f), Offset(x,size.height), 1.5.dp.toPx())
            }
            if (anchor != null && anchor in start..end) mark(anchor, paint.secondary)
            mark(cursor, paint.primary)
        }
    }
}
