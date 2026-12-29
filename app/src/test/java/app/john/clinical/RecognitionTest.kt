package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RecognitionTest {
    @Test fun partialMultiChoiceNeedsReview() {
        for (separator in listOf(", ", " + ", "; ")) {
            val partial = hits("Ознаки альфа${separator}гамма").single()
            assertFalse(partial.clear)
            assertEquals("sign=alpha", partial.signature())
            assertEquals("sign=alpha+beta", hits("Ознаки альфа${separator}бета").single().signature())
        }
        assertEquals(listOf("sign=alpha", "pulse=150"),
            hits("Ознаки альфа, ЧСС 150").filter { it.clear }.map { it.signature() })
    }

    @Test fun headingsStopAtParagraphsAndInterveningTimestamps() {
        val gap = hits("14:00\nЧСС 150\n\nЧДР 28")
        assertNotNull(gap.first().time)
        assertNull(gap.last().time)
        assertNull(hits("Факт:\n14:00\nЧСС 150\n***\nЧДР 28").last().time)
        val e = entry("14:00\n14:30 ЧСС 150\nЧДР 28")
        val only = setOf(e.blockIds!!.last())
        val selected = catalog.recognizer.recognize(e, only, ZoneOffset.UTC)
        assertEquals(candidates(e).last().time, selected.candidates.single().time)
    }

    private val dictionary = javaClass.getResourceAsStream("/recognition-example.json")!!.bufferedReader().use { it.readText() }
    private val catalog = ParameterCatalog().mergeConfig(dictionary)
    private val now = Instant.parse("2026-12-28T15:00:00Z").toEpochMilli()
    private val base = Workspace(cases = listOf(ClinicalCase("lira", "Ліра", ""), ClinicalCase("b", "Б", "")), catalog = catalog)
    private fun entry(text: String, id: String = "e") = JournalEntry(id, "lira", now, "", text,
        syntaxVersion = 1).withBlockIds(null)
    private fun candidates(e: JournalEntry, cat: ParameterCatalog = catalog) =
        cat.recognizer.recognize(e, zone = ZoneOffset.UTC).candidates
    private fun hits(text: String) = candidates(entry(text))
    private fun ObservationCandidate.edit(): RecognitionEdit {
        val d = draft(alternatives.single())
        return RecognitionEdit(d.copy(timeConfirmed = true), source.ref.entryId)
    }
    private fun ObservationCandidate.check() = ReviewedCandidate(this, edit())
    private fun reject(action: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { action() }
    private fun ObservationCandidate.signature(): String {
        val proposal = alternatives.single()
        val d = draft(proposal)
        val values = d.values(catalog.versions, null).joinToString("/") { row ->
            val v = row.value
            v.number?.display() ?: v.flag?.toString() ?: v.optionIds.joinToString("+")
        }
        return proposal.parameter.id + "=" + values
    }

    @Test fun syntheticCorpus() {
        // One exact prediction is a whole measurement, with ordered component lexemes and modifier.
        val positive = listOf(
            "ЧСС 150" to "pulse=150", "чСс150" to "pulse=150", "HR:150" to "pulse=150",
            "ЧСС = 150" to "pulse=150", "ЧСС — 150" to "pulse=150",
            "ЧНК 1.50" to "refill=1.50", "ЧНК 1,5" to "refill=1,5",
            "чдр ~30" to "rate=~30", "ЧДР ≈30" to "rate=~30",
            "ЧДР 28-32" to "rate=28–32", "ЧДР 28–32" to "rate=28–32",
            "ЧДР >30" to "rate=>30", "ЧДР <30" to "rate=<30",
            "ЧДР ≤35" to "rate=≤35", "ЧДР >=30" to "rate=≥30",
            "ЧНК −1,50" to "refill=−1,50",
            "ЧСС 150 ЧНК 1.5 ЧДР 25" to "pulse=150;refill=1.5;rate=25",
            "ЧСС 150, ЧНК 1,5, ЧДР 25" to "pulse=150;refill=1,5;rate=25",
            "ЧНК 1,50, температура 38,4" to "refill=1,50;temp=38,4",
            "маса 3,2кг" to "weight=3,2", "Маса 3.2 кг" to "weight=3.2",
            "38,4°C" to "temp=38,4", "Температура 38.4 °C" to "temp=38.4",
            "об'єм 5мл" to "volume=5", "вода 5 мл" to "drink=5",
            "Слизові бліді" to "colour=pale", "слизові бліда" to "colour=pale",
            "Блювання є" to "event=true", "блювання немає" to "event=false",
            "Активність зросла" to "level=up", "Ознаки альфа, бета" to "sign=alpha+beta",
            "ат 118/65" to "pressure=118/65", "АТ 118/65 ЧСС 176" to "pressure=118/65/176",
            "ат 118 65 176" to "pressure=118/65/176",
            "ЧСС 150\nЧСС 150\nЧСС 150" to "pulse=150;pulse=150;pulse=150"
        )
        val negative = listOf(
            "Якщо ЧДР стане більше 35, переглянути рішення.", "Хочу отримати температуру 38.2.",
            "Повторити ЧСС через 20 хв.", "Чи була ЧСС 150?", "Очікую ЧДР 25.",
            "ЧСС 150 не підтверджена.", "Температура вчора 38.5, зараз 37.8.",
            "Раніше ЧДР 28, зараз 34.", "Цільова температура 38.4.", "АТ не вимірював.",
            "ЧСС не 150, а 175.", "слизові не бліді", "слизові невідомі", "маса 38 мл",
            "5мл", "ЧСС 1,5", "ЧСС 1.2.3", "14:20", "25.01.2026", "+380 65 176",
            "https://example.com/HR150", "версія 1.2", "№ 123", "> ЧСС 150", "118 65 176",
            "38.4", "ат 118", "Рішення: ЧДР 35", "Очікування: ЧДР 28", "Захід: ЧСС 20",
            "~~~\nЧСС 150\n~~~", "Факт:\n~~~\nЧСС 150\n~~~", "ЧСС 14:20"
        )
        var tp = 0
        var fp = 0
        var fn = 0
        var unclear = 0
        val errors = mutableListOf<String>()
        for ((sample, expected) in positive + negative.map { it to "" }) {
            val rows = hits(sample)
            unclear += rows.count { !it.clear }
            val truth = expected.split(';').filter(String::isNotEmpty).toMutableList()
            val actual = rows.filter { it.clear }.map { it.signature() }
            for (guess in actual) if (truth.remove(guess)) tp++ else fp++
            fn += truth.size
            if (expected != actual.joinToString(";")) errors += "$sample → $actual"
        }
        println("LW_CORPUS docs=" + (positive.size + negative.size) + " tp=$tp fp=$fp fn=$fn unclear=$unclear")
        if (errors.isNotEmpty()) println("LW_CORPUS_ERRORS " + errors)
        assertEquals(emptyList<String>(), errors)
    }

    @Test fun suffixCannotRestartInsideNumber() {
        for (raw in listOf("38,4", "38.40", "−3.20", "28–32", "~34", "≤35")) {
            val hit = hits(raw + "°C").single()
            assertTrue(hit.clear)
            assertEquals("temp=" + raw, hit.signature())
        }
    }

    @Test fun liraAndBackup() {
        val e = entry("""14:20

Факт:
Температура 38.4
ЧДР 32
ЧНК 1.5
АТ 118/65 ЧСС 176
Слизові бліді

Інтерпретація:
Попередня динаміка змінилася.

Питання:
Чи була ЧДР 28 під час попереднього огляду?

Рішення:
Якщо ЧДР стане більше 35, переглянути рішення.

Захід:
Повторити огляд через 20 хвилин.""").markEntry(true)
        val second = entry("ат:\n118 65 176\n121 62 180\n119 64 178", "b")
        val third = entry("38.4\n118 65 176", "c")
        val ws = base.copy(journalEntries = listOf(e, second, third))
        val rows = candidates(e)
        assertTrue(ws.observations.sessions.isEmpty())
        assertEquals(listOf("temp=38.4", "rate=32", "refill=1.5", "pressure=118/65/176", "colour=pale"),
            rows.map { it.signature() })
        assertTrue(rows.all { it.clear && it.time!!.context.observedAt == now - 40 * 60_000L })
        assertEquals("АТ 118/65 ЧСС 176", rows[3].fragment)
        val series = candidates(second)
        assertEquals(listOf("pressure=118/65/176","pressure=121/62/180","pressure=119/64/178"), series.map { it.signature() })
        assertTrue(candidates(third).none { it.clear })
        val batch = (rows + series).map { it.check() }
        val saved = ws.confirmCandidates("lira", batch, now)
        assertEquals(9, saved.observations.index.bySeries.values.single().sumOf { it.current.values.size })
        assertTrue(saved.observations.index.projected.isEmpty())
        assertEquals(e, saved.journalEntries.first())
        assertSame(saved, saved.confirmCandidates("lira", batch, now))
        val changed = saved.saveJournalEntry(e.copy(markdown = e.markdown.replace("38.4", "38.7")))
        val source = saved.observations.sessions.first().current.sources.single()
        assertEquals(QuoteState.CHANGED, JournalIndex(changed).state("lira",source))
        assertTrue(source.content.contains("38.4"))
        val output = ByteArrayOutputStream()
        WorkspaceBackup.write(changed, output)
        assertEquals(changed, WorkspaceBackup.read(output.toByteArray().inputStream()))
        assertEquals(saved.observations.sessions.first(), ObservationStorage.decode(ObservationStorage.encode(saved.observations.sessions.first())))
        val deleted = changed.deleteJournalEntry("lira", "e")
        assertNull(deleted.observations.sessions.first().current.recognition)
        assertTrue(deleted.observations.sessions.first().current.sources.isEmpty())
    }

    @Test fun reviewDraftAndConflicts() {
        val e = entry("Факт:\r\n😀 ЧСС 150 ЧНК\u00a0 1,5 ЧДР 25")
        val ws = base.copy(journalEntries = listOf(e))
        val (first, second, last) = candidates(e)
        assertEquals("ЧНК\u00a0 1,5", second.fragment)
        val original = first.edit()
        val fixed = original.copy(draft = original.draft.copy(inputs = original.draft.inputs.mapValues { FieldInput("151") }))
        val json = Json.encodeToString(RecognitionEdit.serializer(), fixed.detached())
        assertFalse(json.contains("ЧНК"))
        assertEquals(fixed, Json.decodeFromString(RecognitionEdit.serializer(), json).restore(first))
        val cleanup = DraftCleanup.between(ws, ws.deleteJournalEntry("lira","e"))!!
        assertNull(cleanup.clean("recognition/" + first.id, json))
        val edited = ReviewedCandidate(first, fixed)
        val saved = ws.confirmCandidates("lira", listOf(edited, second.check()), now).decide(last,true)
        val again = candidates(e)
        assertEquals(2, again.count { RecognitionHistory(saved).registration(it).session != null })
        assertTrue(saved.recognitionDecisions.getValue(again.last().id).rejected)
        assertTrue(saved.observations.sessions.first().current.recognition!!.corrected)
        assertEquals("151", saved.observations.sessions.first().current.values.first().value.number!!.lower)
        val latest = catalog.latest.getValue("pulse")
        val upgraded = catalog.save(latest.copy(recognition = RecognitionRules(aliases = listOf("тт"))))
        assertEquals("pulse=10", candidates(entry("тт 10"), upgraded).single().signatureFor(upgraded))
        assertFalse(candidates(entry("HR 125"), upgraded).any { it.clear })
        val clash = upgraded.save(Parameter("тт", ValueKind.INTEGER))
        assertEquals(2, candidates(entry("тт 10"), clash).single().alternatives.size)
        reject { ws.copy(catalog = upgraded).confirmCandidates("lira", listOf(edited)) }
        reject { ws.confirmCandidates("b", listOf(edited)) }
        reject { ws.saveJournalEntry(e.copy(markdown = "Факт: інший")).confirmCandidates("lira", listOf(edited)) }
        reject { ws.copy(journalEntries = listOf(e.copy(blockIds = listOf("other")))).confirmCandidates("lira", listOf(edited)) }
        reject { ws.deleteJournalEntry("lira","e").confirmCandidates("lira", listOf(edited)) }
        reject { ws.confirmCandidates("lira", listOf(edited, ReviewedCandidate(second, second.edit().copy(
            draft = second.edit().draft.copy(inputs = emptyMap()))))) }
        assertTrue(ws.observations.sessions.isEmpty())
        val manual = ws.record(original.draft.copy(operation = "manual"))
        assertNotNull(RecognitionHistory(manual).registration(first).conflict)
    }

    private fun ObservationCandidate.signatureFor(cat: ParameterCatalog): String {
        val option = alternatives.single()
        return option.parameter.id + "=" + draft(option).values(cat.versions, null).single().value.number!!.display()
    }

    @Test fun timeAndLegacy() {
        val old = entry("14:20 ЧСС 150\nО 14:35 температура 38.2\n15 хв тому ЧДР 28").copy(syntaxVersion = 0, blockIds = null)
        val before = base.copy(journalEntries = listOf(old))
        val rows = candidates(old)
        assertEquals(listOf(40,25,15).map { now - it * 60_000L }, rows.map { it.time!!.context.observedAt })
        val saved = before.confirmCandidates("lira",rows.map { it.check() }, now)
        assertEquals(3, saved.observations.sessions.map { it.timestamp }.distinct().size)
        assertTrue(before.journalEntries.single().blockIds == null)
        val midnight = old.copy(occurredAt = now - 15 * 3600_000L, markdown = "15 хв тому ЧДР 28")
        assertEquals(midnight.occurredAt - 900000, candidates(midnight).single().time!!.context.observedAt)
        assertNull(candidates(midnight.copy(markdown = "23:55 ЧДР 28")).single().time)
        assertFalse(hits("ЧДР 28").single().edit().draft.copy(timeConfirmed = false).timeConfirmed)
        assertNull(hits("12:00 13:20 ЧДР 28").single().time)
    }

    @Test fun originalMarkdownRangesAndPartialSelection() {
        val e = entry("😀 до\r\nФакт:\r\n\\f: ЧСС 150\r\nЧСС 150\r\n***\r\nРезультат:  ЧСС 150\nЧСС 150")
        val all = candidates(e)
        assertEquals(4, all.size)
        assertEquals(4, all.map { it.documentRange }.distinct().size)
        assertTrue(all.all { e.markdown.substring(it.documentRange) == "ЧСС 150" })
        val only = catalog.recognizer.recognize(e, setOf(all.first().source.ref.blockId))
        assertEquals(2, only.candidates.size)
        val ws = base.copy(journalEntries = listOf(e))
        val checked = all.map { it.check() }
        val saved = ws.confirmCandidates("lira", checked + checked, now)
        assertEquals(4, saved.observations.sessions.size)
        assertTrue(saved.observations.index.projected.isEmpty())
    }

    @Test fun rejectedAndDeferredCandidatesNeedExplicitReturn() {
        val e = entry("ЧСС 120\nЧНК 1.5")
        val (one, two) = candidates(e)
        val ws = base.copy(journalEntries = listOf(e)).decide(one, true).decide(two, false)
        reject { ws.confirmCandidates("lira", listOf(one.check())) }
        reject { ws.confirmCandidates("lira", listOf(two.check())) }
        val out = ByteArrayOutputStream()
        WorkspaceBackup.write(ws, out)
        val restored = WorkspaceBackup.read(out.toByteArray().inputStream())
        assertEquals(ws, restored)
        val done = restored.decide(two, null).confirmCandidates("lira", listOf(two.check()))
        assertEquals(1, done.observations.sessions.size)
        assertTrue(done.deleteJournalEntry("lira", "e").recognitionDecisions.isEmpty())
    }

    @Test fun unitConflictAndStaleComponentCannotSilentlyRegister() {
        val wrong = hits("маса 38 мл").single()
        assertEquals(MatchQuality.CONFLICT, wrong.alternatives.single().quality)
        assertTrue(wrong.alternatives.single().inputs.isEmpty())
        val changed = catalog.save(catalog.latest.getValue("high").copy(unit = "u"))
        val e = entry("ат 118 65 176")
        val stale = candidates(e, changed).single()
        assertFalse(stale.clear)
        reject { base.copy(journalEntries = listOf(e), catalog = changed).confirmCandidates("lira", listOf(stale.check())) }
    }

    @Test fun competingTemplatesAndFreeText() {
        val other = Parameter("Інше", ValueKind.DECIMAL, "°C", recognition = RecognitionRules(templates = listOf("{value}°C")))
        val cat = catalog.save(other)
        val c = candidates(entry("38.4°C"), cat).single()
        assertFalse(c.clear)
        assertEquals(2, c.alternatives.size)
        val text = Parameter("Коментар", ValueKind.TEXT, recognition = RecognitionRules(templates = listOf("опис {value}")))
        val cat2 = catalog.save(text)
        val value = candidates(entry("опис AbC  ОдИн 😀"), cat2).single().alternatives.single().inputs.values.single()
        assertEquals("AbC  ОдИн 😀", value.text)
    }

    @Test fun configurationAndCompatibility() {
        assertEquals(catalog, ParameterCatalog().mergeConfig(catalog.exportConfig()))
        val core = WorkspaceCodec.decode(WorkspaceCodec.encode(base))
        assertEquals(catalog, core.catalog)
        assertTrue(candidates(entry("ЧСС 150"), core.catalog).single().clear)
        val p = catalog.latest.getValue("pressure")
        for (invalid in listOf("x {sys}", "x {unknown}", "{sys}{dia}", "{sys} {dia} {sys}", "x {sys} {dia}}")) {
            reject { catalog.save(p.copy(recognition = RecognitionRules(templates = listOf(invalid)))) }
        }
        val v6 = base.copy(catalog = ParameterCatalog(listOf(Parameter("Тип", ValueKind.INTEGER))))
        val out = ByteArrayOutputStream()
        WorkspaceBackup.write(v6, out)
        val text = out.toString("UTF-8").replace("\"version\":10", "\"version\":6")
            .replace(",\"recognition\":null","").replace(",\"recognitionDecisions\":{}","")
        assertEquals(v6, WorkspaceBackup.read(text.byteInputStream()))
    }
}
