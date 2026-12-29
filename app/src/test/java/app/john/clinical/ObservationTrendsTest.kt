package app.john.clinical

import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test

class ObservationTrendsTest {
    private val p = Parameter("X", ValueKind.DECIMAL, "u")
    private val base = Workspace(catalog = ParameterCatalog().save(p),
        cases = listOf(ClinicalCase("a","Ліра",""), ClinicalCase("b","Б","")))

    private fun sample(t: Long?, value: String, parameter: Parameter = p, case: String = "a") =
        ObservationDraft(case, listOf(parameter.version),
            ObservationContext(t, if (t == null) TimePrecision.UNKNOWN else TimePrecision.EXACT),
            mapOf(parameter.version + "/" + parameter.version to FieldInput(text = value)))

    @Test fun byFactNotDocumentation() {
        val data = base.record(sample(200, "2,30"), 400).record(sample(100, "1.10"),500)
            .record(sample(null,"9"),600).record(sample(300,"6",case="b"),700)
        val index = CaseTrends(data,"a")
        assertEquals(listOf(100L,200L), index.moments)
        assertEquals(1,index.undated.size)
        val t = index.tracks.getValue(p.id)
        assertTrue(t.through(99).isEmpty())
        assertEquals(100L, t.through(200,false).single().at)
        assertEquals("1.20", t.through(200).single().difference(t.through(150).single())!!.toPlainString())
        assertEquals(100L,index.nearest(150))
        assertEquals(200L,index.nearest(151))
        assertEquals(200L,index.nearest(999))
    }

    @Test fun revisedAndVoided() {
        val data = base.record(sample(100,"3"),400)
        val next = data.record(data.observations.sessions.single().correctDraft().copy(
            context=ObservationContext(200), reason="час"),500)
        assertEquals(listOf(200L),CaseTrends(next,"a").moments)
        val gone = next.record(next.observations.sessions.single().correctDraft().copy(reason="помилка"),600,void=true)
        assertTrue(CaseTrends(gone,"a").tracks.isEmpty())
    }

    @Test fun noFalseDelta() {
        val changed = base.catalog.save(p.copy(unit="v"))
        val ws = base.copy(catalog=changed).record(sample(10,"1"),100,historic=true)
            .record(sample(20,"2",changed.latest.getValue(p.id)),100)
        val rows = CaseTrends(ws,"a").tracks.getValue(p.id).points
        assertNull(rows.last().difference(rows.first()))
        for (token in listOf("~1", "1–2", "≤2", ">1")) {
            val points = CaseTrends(base.record(sample(10,token),100).record(sample(20,"2"),100),"a")
                .tracks.getValue(p.id).points
            assertNull(points.last().difference(points.first()))
        }
        val approximate = sample(10,"1").copy(context=ObservationContext(10,TimePrecision.APPROXIMATE))
        val points = CaseTrends(base.record(approximate,100).record(sample(20,"2"),100),"a")
            .tracks.getValue(p.id).points
        assertNull(points.last().difference(points.first()))
    }

    @Test fun tiesAreNotSequential() {
        val ws = base.record(sample(10,"2"),20).record(sample(10,"3"),30)
        val track = CaseTrends(ws,"a").tracks.getValue(p.id)
        assertEquals(2,track.through(10).size)
        assertEquals(2,track.window(10,10).size)
        assertTrue(track.through(10,false).isEmpty())
        assertNull(track.points.last().difference(track.points.first()))
    }

    @Test fun eventsAndBoundaries() {
        val event = Execution("x","a","y","Огляд",15,90)
        val doc = TextVersion("v", Subject("a", SubjectKind.CASE_MODEL,"a"),"текст",20)
        val ws = base.copy(domain=JournalDomain(executions=listOf(event,event.copy(id="z",occurredAt=null),
            event.copy(id="u",voidedAt=99), event.copy(caseId="b")),versions=listOf(doc)),
            journalEntries=listOf(JournalEntry("n","a",10,"","Рішення: тест",syntaxVersion=1)))
        val index = CaseTrends(ws,"a")
        assertEquals(listOf(10L,15L,20L),index.moments)
        assertEquals(listOf("текст","Огляд"),index.between(20,10).map { it.body })
        assertEquals(1,index.undatedActions.size)
    }

    @Test fun densePreviewKeepsExtremesAndFullResolutionCursor() {
        val first = base.record(sample(0,"3"),1).observations.sessions.single()
        val rows = (0L until 50_000L).map { time ->
            val value = when (time) { 61L -> "-12"; 62L -> "100"; 63L -> "~20"; else -> "3" }
            val row = first.current.values.single().copy(id="v$time", value=ObservationValue(
                number=NumericValue.parse(value,ValueKind.DECIMAL)))
            first.copy(id="s$time", history=listOf(first.current.copy(operation="s$time",
                context=ObservationContext(time), values=listOf(row), savedAt=time)))
        }
        val track = CaseTrends(base.copy(observations=ObservationBook(rows)), "a").tracks.getValue(p.id)
        val preview = track.preview(0,49_999)
        assertTrue(preview.size <= 1080)
        assertTrue(preview.map { it.at }.containsAll(listOf(61L,62L,63L)))
        assertEquals(64L,track.through(64).single().at)
        assertEquals(50000,track.points.size)
    }

    @Test fun intervalEndIsNavigableAndCompositePartsKeepTheirSource() {
        val q = Parameter("Y",ValueKind.INTEGER,behavior=TemporalBehavior.INTERVAL)
        val group = Parameter("Z",ValueKind.COMPOSITE,parts=listOf(Component(p.version), Component(q.version)))
        val data = base.copy(catalog=base.catalog.save(q).save(group))
        val draft = ObservationDraft("a",listOf(group.version),ObservationContext(10),inputs=mapOf(
            group.version+"/"+p.version to FieldInput("1"), group.version+"/"+q.version to FieldInput("2",end=15)))
        val index = CaseTrends(data.record(draft,20),"a")
        assertEquals(listOf(10L,15L),index.moments)
        assertEquals(2,index.tracks.size)
        assertEquals(setOf(draft.operation),index.tracks.values.map { it.points.single().session.id }.toSet())
    }
}
