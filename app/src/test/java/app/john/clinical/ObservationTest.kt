package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.ui.journal.journalTimeline
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ObservationTest {
    private val patient = ClinicalCase("lira", "Ліра", "")
    private val temp = Parameter("Температура", ValueKind.DECIMAL, "°C")
    private val pulse = Parameter("ЧСС", ValueKind.INTEGER, "/хв")
    private val breath = Parameter("ЧДР", ValueKind.INTEGER, "/хв")
    private val refill = Parameter("ЧНК", ValueKind.DURATION, "с")
    private val systolic = Parameter("Систолічний тиск", ValueKind.INTEGER)
    private val diastolic = Parameter("Діастолічний тиск", ValueKind.INTEGER)
    private val colour = Parameter("Колір слизових", ValueKind.ENUM, options = listOf(ParameterOption("Рожеві")), allowOther = true)
    private val level = Parameter("Активність", ValueKind.ORDINAL, options = listOf(ParameterOption("Активна", "1", "Рухається")))
    private val water = Parameter("Спожита вода", ValueKind.DECIMAL, "мл", TemporalBehavior.ACCUMULATION)
    private val event = Parameter("Окрема подія", ValueKind.BOOLEAN, behavior = TemporalBehavior.EVENT)
    private val interval = Parameter("Інтервал спостереження", ValueKind.TEXT, behavior = TemporalBehavior.INTERVAL)
    private val multi = Parameter("Ознаки", ValueKind.MULTI, options = listOf(ParameterOption("А"), ParameterOption("Б")))
    private val state = Parameter("Стан", ValueKind.BOOLEAN, behavior = TemporalBehavior.STATE)
    private val attribute = Parameter("Властивість", ValueKind.TEXT, behavior = TemporalBehavior.ATTRIBUTE)
    private val pressure = Parameter("Тонометрія", ValueKind.COMPOSITE,
        parts = listOf(systolic, diastolic, pulse).map { Component(it.version) })
    private val set = ObservationSet("Швидкий огляд", listOf(temp, breath, refill, colour, level, pressure, state).map { it.id })
    private val catalog = ParameterCatalog(listOf(temp, pulse, breath, refill, systolic, diastolic, colour, level,
        water, event, interval, multi, state, attribute, pressure), pinned = setOf(temp.id), contexts = listOf("Сон", "Спокій"))
        .save(set)
    private val base = Workspace(cases = listOf(patient, ClinicalCase("other", "Б", "")), catalog = catalog)
    private val start = Instant.parse("2026-12-28T14:00:00Z").toEpochMilli()
    private val now = start + 3_600_000
    private fun draft(vararg p: Parameter) = ObservationDraft(patient.id, p.map { it.version }, ObservationContext(start))
    private fun ObservationDraft.fill(vararg values: FieldInput): ObservationDraft {
        val fields = catalog.versions.fields(roots)
        return copy(inputs = fields.zip(values.toList()).associate { it.first.key to it.second })
    }
    private fun ObservationDraft.numbers(vararg values: String) = fill(*values.map { FieldInput(it) }.toTypedArray())
    private fun export(ws: Workspace) = ByteArrayOutputStream().use {
        WorkspaceBackup.write(ws, it)
        it.toString("UTF-8")
    }
    private fun restored(ws: Workspace): Workspace {
        val result = WorkspaceBackup.read(export(ws).byteInputStream())
        assertEquals(ws, result)
        assertEquals(ws, WorkspaceCodec.decode(WorkspaceCodec.encode(ws)))
        assertEquals(ws.observations.sessions, ws.observations.sessions.map { ObservationStorage.decode(ObservationStorage.encode(it)) })
        return result
    }
    private fun retry(d: ObservationDraft) = Json.decodeFromString(ObservationDraft.serializer(),
        Json.encodeToString(ObservationDraft.serializer(), d))
    private fun reject(block: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { block() }

    @Test fun exactNumbersAndBounds() {
        for ((raw, modifier) in listOf("38,40", "~38.4", "38.2–38.5", "<38.5", ">38.5", "<=38.5", ">=38.5")
            .zip(ModifierKind.entries)) {
            val row = base.record(draft(temp).numbers(raw), now).observations.sessions.single().current.values.single()
            assertEquals(modifier, row.value.number!!.modifier)
            assertEquals(raw.replace("<=", "≤").replace(">=", "≥"), row.value.number!!.display())
        }
        assertEquals("-1,2000", NumericValue.parse("-1,2000", ValueKind.DECIMAL).lower)
        reject { FieldInput("1.0").value(pulse) }
        reject { FieldInput("-1").value(refill) }
        reject { FieldInput("12–10").value(temp) }
        reject { FieldInput("<1–2").value(temp) }
    }

    @Test fun explicitAndOmittedValues() {
        assertNull(FieldInput().value(state))
        assertEquals(false, FieldInput(flag = false).value(state)!!.flag)
        assertEquals("Інше", FieldInput("Інше").value(colour)!!.text)
        assertNull(FieldInput().value(multi))
        val both = FieldInput(options = multi.options.map { it.id })
        assertEquals(2, both.value(multi)!!.optionIds.size)
        reject { both.value(level) }
        reject { FieldInput(status = ValueStatus.ABSENT).value(state) }
        for (status in listOf(ValueStatus.UNKNOWN, ValueStatus.FAILED, ValueStatus.CONFLICT,
            ValueStatus.INAPPLICABLE, ValueStatus.ABSENT)) {
            val result = base.record(draft(multi).fill(FieldInput(status = status)), now)
            assertEquals(status, restored(result).observations.sessions.single().current.values.single().value.status)
        }
        val ws = base.record(draft(water, event, multi, state, attribute).fill(FieldInput("10.00"),
            FieldInput(status = ValueStatus.OCCURRED), both, FieldInput(flag = false), FieldInput("а\nб")), now)
        assertEquals(5, restored(ws).observations.sessions.single().current.values.size)
    }

    @Test fun quickExamSkipsBlankAndPreservesHistoricalConfiguration() {
        val exam = ObservationDraft(patient.id, catalog.resolve(set.parameters),
            ObservationContext(start, source = InformationSource.PERSON, tags = catalog.contexts, method = "опис"))
        val input = exam.fill(FieldInput("38,4"), FieldInput("28"), FieldInput("1,5"),
            FieldInput(options = listOf(colour.options.single().id)), FieldInput(options = listOf(level.options.single().id)))
        val ws = base.record(retry(input), now)
        assertEquals(5, ws.observations.index.projected.getValue(patient.id).single().current.values.size)
        reject { base.record(exam, now) }
        val next = catalog.save(temp.copy(unit = "F")).save(level.copy(options = listOf(ParameterOption("Інша"))))
            .save(colour.copy(options = listOf(ParameterOption("Інші")))).save(pressure.copy(parts = pressure.parts.take(2)))
            .save(set.copy(parameters = listOf(pressure.id)))
        val updated = restored(ws.copy(catalog = next.copy(presets = emptyList())))
        val summary = updated.observations.sessions.single().summary(updated.catalog)
        assertTrue("38,4 °C" in summary && "Активна" in summary && "Рожеві" in summary)
        assertTrue(input.historical(next))
        reject { base.copy(catalog = next).record(input, now) }
        restored(base.copy(catalog = next).record(input, now, historic = true))
        val archived = catalog.copy(archived = setOf(pulse.id))
        reject { archived.resolve(set.parameters) }
        restored(ws.copy(catalog = archived))
        val config = updated.catalog.exportConfig()
        assertFalse("Ліра" in config || "38,4" in config)
        assertEquals(updated.catalog, ParameterCatalog().mergeConfig(config))
    }

    @Test fun independentSeriesWithCorrectionsAndNoReplay() {
        val first = draft(pressure).numbers("118", "65", "176").copy(series = "series")
        var ws = base.record(first, now)
        assertSame(ws, ws.record(retry(first), now))
        var next = first
        for ((n, values) in listOf(listOf("121", "62", "180"), listOf("119", "64", "178"),
            listOf("119", "64", "178"), listOf("119", "64", "178")).withIndex()) {
            next = next.next(start + (n + 1) * 40_000)
            assertTrue(next.inputs.isEmpty() && next.sources.isEmpty() && next.context.tags.isEmpty())
            next = retry(next.numbers(*values.toTypedArray()))
            ws = ws.record(next, now)
        }
        val sessions = ws.observations.index.bySeries.getValue("series")
        assertEquals(5, sessions.size)
        val timeline = journalTimeline(emptyList(), measurements = ws.observations.index.projected.getValue(patient.id))
        assertEquals(5, timeline.values.single().single().readings.size)
        reject { ws.record(first.copy(caseId = "other"), now) }
        assertEquals(9, sessions.take(3).flatMap { it.group(pressure.version) }.distinctBy { it.id }.size)
        assertEquals(5, ws.observations.index.history(patient.id, pulse.id, catalog).size)
        val last = sessions.last()
        val edit = last.correctDraft().numbers("120", "64", "178").copy(reason = "Описка")
        val corrected = restored(ws.record(retry(edit), now + 1))
        val current = corrected.observations.sessions.last()
        assertEquals(last.id, current.id)
        assertEquals(last.current.values.map { it.id }, current.current.values.map { it.id })
        assertEquals(last.current, current.history.first())
        assertEquals(now + 1, current.current.savedAt)
        assertEquals("120", current.current.values.first().value.number!!.lower)
        reject { corrected.record(last.correctDraft(), now) }
        val voided = restored(corrected.record(current.correctDraft(), now + 2, void = true))
        assertEquals(4, voided.observations.index.projected.getValue(patient.id).size)
        val repeat = current.repeatDraft(catalog, now)
        assertTrue(repeat.inputs.isEmpty() && repeat.series == null && repeat.context.observedAt == now)
    }

    @Test fun incompleteCompositeAndAtomicValidation() {
        reject { base.record(draft(temp, pressure).numbers("38", "118"), now) }
        assertTrue(base.observations.sessions.isEmpty())
        val input = draft(pressure).fill(FieldInput("118"), FieldInput("65"), FieldInput(status = ValueStatus.FAILED))
        assertEquals(3, restored(base.record(input, now)).observations.sessions.single().current.values.size)
        val short = pressure.copy(parts = pressure.parts.take(2) + Component(pulse.version, false))
        val version = catalog.save(short)
        val form = ObservationDraft(patient.id, version.resolve(listOf(pressure.id)), ObservationContext(start))
        val p = version.versions.fields(form.roots)
        val filled = form.copy(inputs = p.take(2).associate { it.key to FieldInput("60") })
        restored(base.copy(catalog = version).record(filled, now))
    }

    @Test fun timePrecisionAndIntervals() {
        val midnight = Instant.parse("2026-12-29T00:05:00Z").toEpochMilli()
        val ago = ObservationContext.ago(15, midnight)
        assertEquals(Instant.parse("2026-12-28T23:50:00Z").toEpochMilli(), ago.observedAt)
        val input = draft(temp).numbers("38.6")
        assertEquals(ago, retry(input.copy(context = ago)).context)
        val late = input.copy(context = ObservationContext(start + 35 * 60_000, TimePrecision.APPROXIMATE))
        val ws = base.record(late, now)
        val old = ws.observations.sessions.single()
        assertEquals(now, old.recordedAt)
        assertEquals(late.context.observedAt, old.timestamp)
        val changed = restored(ws.record(old.correctDraft().copy(context = ObservationContext(null, TimePrecision.UNKNOWN)), now + 1))
        assertNull(changed.observations.sessions.single().current.context.observedAt)
        assertEquals(now, changed.observations.sessions.single().timestamp)
        reject { base.record(input.copy(context = ObservationContext(now + 1)), now) }
        val open = draft(interval).numbers("початок")
        val pending = restored(base.record(open, now))
        val active = pending.observations.index.active(patient.id, catalog).single()
        val completed = active.correctDraft().fill(FieldInput("початок", end = now))
        assertTrue(restored(pending.record(completed, now)).observations.index.active(patient.id, catalog).isEmpty())
        restored(base.record(open.fill(FieldInput("текст", end = now)), now))
        reject { base.record(open.fill(FieldInput("текст", end = start - 1)), now) }
    }

    @Test fun journalLinksCleanupAndHistoricalQuotes() {
        val entry = JournalEntry("j", patient.id, start, "", "ЧДР 32\nЧНК 2\nТемпература 38.6", syntaxVersion = JournalSyntax.CURRENT)
        val data = base.saveJournalEntry(entry)
        val saved = data.journalEntries.single()
        val quotes = saved.savedBlocks().map(saved::snapshot)
        val input = draft(breath, refill, temp).numbers("32", "2", "38.6").copy(sources = quotes)
        reject { data.record(input.copy(timeConfirmed = false), now) }
        val ws = restored(data.record(retry(input), now))
        assertEquals(saved, ws.journalEntries.single())
        assertEquals(1, journalTimeline(ws.journalEntries,
            measurements = ws.observations.index.projected[patient.id].orEmpty()).values.flatten().size)
        assertTrue(ws.observations.index.projected.isEmpty())
        assertEquals(3, ws.observations.index.byBlock.getValue(quotes.first().ref).single().current.values.size)
        assertEquals(quotes.first(), JournalIndex(ws).current(patient.id, quotes.first().ref))
        val repeated = draft(temp).numbers("38.6").copy(sources = quotes.take(1))
        reject { ws.record(repeated, now) }
        restored(ws.record(repeated, now, repeatSource = true))
        reject { data.record(input.copy(caseId = "other"), now) }
        val modified = ws.saveJournalEntry(entry.copy(markdown = entry.markdown.replace("32", "35")))
        assertEquals(QuoteState.CHANGED, JournalIndex(modified).state(patient.id, quotes.first()))
        val lost = restored(modified.saveJournalEntry(entry.copy(markdown = "інший запис")))
        assertEquals(1, lost.observations.index.projected.getValue(patient.id).size)
        val deleted = restored(ws.deleteJournalEntry(patient.id, entry.id))
        assertTrue(deleted.observations.sessions.single().current.sources.isEmpty())
        val cleaned = DraftCleanup.between(ws, deleted)!!.clean("observations/lira",
            Json.encodeToString(ObservationDraft.serializer(), input))!!
        assertFalse("Температура" in cleaned)
        val retained = restored(ws.deleteJournalEntry(patient.id, entry.id, true))
        assertEquals(LostBlock.ENTRY_DELETED, retained.observations.sessions.single().current.sources.first().lost)
        val reply = entry.copy(id = "next", observationRevision = input.operation)
        restored(ws.saveJournalEntry(reply))
        reject { ws.saveJournalEntry(reply.copy(caseId = "other")) }
    }

    @Test fun legacyBackupsAndVersionGuards() {
        val empty = Workspace(cases = listOf(patient))
        val legacy = export(empty).replace("\"version\":11", "\"version\":5")
            .replace("\"catalog\":" + export(empty).substringAfter("\"catalog\":").substringBefore("\"domain\":"), "")
        assertFalse("observations" in legacy)
        assertEquals(empty, WorkspaceBackup.read(legacy.byteInputStream()))
        assertEquals(empty, WorkspaceCodec.decode("""{"cases":[{"id":"lira","patient":"Ліра","notes":""}]}"""))
        reject { WorkspaceBackup.read(export(base).replace("\"version\":11", "\"version\":5").byteInputStream()) }
        val stored = base.record(draft(pulse).numbers("10"), now)
        reject { WorkspaceBackup.read(export(stored).replace("\"caseId\":\"lira\"", "\"caseId\":\"missing\"").byteInputStream()) }
    }
}
