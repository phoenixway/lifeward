package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class TextObservationTest {
    private val type = JournalSyntax.TEXT_OBSERVATION
    private val base = Workspace(cases = listOf(ClinicalCase("a","Ліра",""),ClinicalCase("b","Б","")))
    private fun entry(text: String, version: Int = JournalSyntax.CURRENT) =
        JournalEntry("e","a",100,"",text,syntaxVersion = version)
    private fun export(w: Workspace) = ByteArrayOutputStream().use { WorkspaceBackup.write(w,it); it.toString("UTF-8") }

    @Test fun grammarAndLegacy() {
        val text = "Спостереження: А\nobs: Б\nсп: В\no: Г\nФакт: Д"
        assertEquals(listOf(type,type,type,"outcome","observation"),parseJournal(text).map { it.type.id })
        assertEquals(listOf("observation","plain","plain","outcome","observation"),parseJournal(text,1).map { it.type.id })
        assertTrue(parseJournal(text,0).all { it.type == JournalSyntax.plain })
        assertEquals("А\nБ",parseJournal("OBS:\nА\nБ\n***\nФакт: В").first().content)
        assertEquals("plain",parseJournal("\\obs: В").single().type.id)
        assertFalse(JournalSyntax.toolsFor(1).any { it.id == type })
        val typed = Continuations.type(type)
        assertNull(JournalEditing("X",1).apply(typed,0))
        assertEquals("Спостереження: X",JournalEditing("X").apply(typed,0)?.text)
        assertTrue(JournalEditing("obs: X\nABC",1).apply(JournalSyntax.registry(1)!!["f"]!!,8) != null)
    }

    @Test fun contextFilterAndHistory() {
        val w = base.saveJournalEntry(entry("Факт: Вчора\nСпостереження: Здається, частіше. Точно.\nobs: Друге"))
        val e = w.journalEntries.single()
        assertEquals(listOf(1,2),JournalFilter(setOf(type)).fragments(e))
        assertEquals(listOf(0),JournalFilter(setOf("observation")).fragments(e))
        assertEquals(2,w.caseContext("a").readings.size)
        assertTrue(w.textObservations("b").isEmpty())
        assertTrue(w.observations.sessions.isEmpty())
        val q = w.textObservations("a").first()
        assertEquals("Здається, частіше. Точно.",q.content)
        val choice = Continuations.forTypes(listOf(type)).first()
        assertEquals(Relation.INTERPRETS,choice.relation)
        val draft = JournalDraft.continuation(listOf(q),choice)
        val next = draft.type(draft.entry.markdown+"Перевірю").commit(w,false)
        assertEquals(next,WorkspaceBackup.read(export(next).byteInputStream()))
        assertEquals(next,WorkspaceCodec.decode(WorkspaceCodec.encode(next)))
    }

    @Test fun noDoubleProjectionAndNoSilentOverwrite() {
        val p = Parameter("X",ValueKind.DECIMAL,"u")
        val w = base.copy(catalog=ParameterCatalog().save(p)).saveJournalEntry(entry("obs: X 12\nobs: Друге"))
        val q = w.textObservations("a").first()
        val d = ObservationDraft("a",listOf(p.version),ObservationContext(20),
            mapOf(p.version + "/" + p.version to FieldInput(text="12")),sources=listOf(q))
        val saved = w.record(d,200)
        assertEquals(listOf("Друге"),saved.textObservations("a").map { it.content })
        assertEquals(listOf(100L,20L),mergeReadings(saved.observations.sessions,saved.textObservations("a")).map { it.at })
        assertEquals(saved,WorkspaceBackup.read(export(saved).byteInputStream()))
        val edited = saved.saveJournalEntry(entry("obs: X 13\nobs: Друге"))
        assertEquals(2,edited.textObservations("a").size)
        assertEquals(q,edited.observations.sessions.single().current.sources.single())
    }

    @Test fun versionTenKeepsOldMeaning() {
        val old = base.saveJournalEntry(entry("Спостереження: Старий запис",1))
        val restored = WorkspaceBackup.read(export(old).replace("\"version\":11","\"version\":10").byteInputStream())
        assertEquals(old,restored)
        assertTrue(restored.textObservations("a").isEmpty())
        assertEquals("observation",restored.journalEntries.single().savedBlocks().single().block.type.id)
        val fake = export(base.saveJournalEntry(entry("obs: Нове"))).replace("\"version\":11","\"version\":10")
        assertThrows(IllegalArgumentException::class.java) { WorkspaceBackup.read(fake.byteInputStream()) }
    }

    @Test fun recognitionWithoutAutomaticRegistration() {
        val config = javaClass.getResourceAsStream("/recognition-example.json")!!.bufferedReader().use { it.readText() }
        val w = base.copy(catalog=ParameterCatalog().mergeConfig(config)).saveJournalEntry(entry("obs: ЧСС 150"))
        val result = w.catalog.recognizer.recognize(w.journalEntries.single())
        assertEquals(type,result.candidates.single().source.type)
        assertTrue(w.observations.sessions.isEmpty())
    }
}
