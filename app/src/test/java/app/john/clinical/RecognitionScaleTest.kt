package app.john.clinical

import app.john.clinical.model.*
import app.john.clinical.data.ObservationStorage
import kotlin.system.measureNanoTime
import org.junit.Assert.*
import org.junit.Test

class RecognitionScaleTest {
    private fun catalog(n: Int) = ParameterCatalog((1..n).map { i ->
        Parameter("Поле$i", ValueKind.DECIMAL, recognition = RecognitionRules(
            aliases = listOf("item$i"), templates = listOf("p$i {value}")))
    })
    private fun sample(i: Int, lines: Int = 1) = JournalEntry("e$i", "case", 1000000L, "",
        List(lines) { "item1 12,50" }.joinToString("\n"), syntaxVersion = 1).withBlockIds(null)

    @Test fun analysisAndBatch() {
        val docs = List(1000) { sample(it) }
        val long = sample(1, 1000)
        for (n in listOf(20, 100, 500)) {
            val catalog = catalog(n)
            val build = measureNanoTime { catalog.recognizer }
            val recognizer = catalog.recognizer
            val short = measureNanoTime { repeat(50) { assertEquals(1, recognizer.recognize(docs[it]).candidates.size) } }
            val big = measureNanoTime { assertEquals(1000, recognizer.recognize(long).candidates.size) }
            for (size in listOf(100,1000)) {
                val scan = measureNanoTime { for (doc in docs.take(size)) assertTrue(recognizer.recognize(doc).candidates.single().clear) }
                println("LW_RECOGNIZE params=$n build_us=" + build/1000 + " short_avg_us=" + short/50000 +
                    " long_us=" + big/1000 + " entries=$size scan_us=" + scan/1000)
            }
        }
        val catalog = catalog(100)
        val base = Workspace(cases = listOf(ClinicalCase("case","Тест","")), catalog = catalog, journalEntries = docs)
        val candidates = docs.map { catalog.recognizer.recognize(it).candidates.single() }
        val prior = List(10000) { i ->
            val p = catalog.definitions.first().version
            val id = "old$i"
            val obs = Observation("v$i", p, p, ObservationValue(number = NumericValue("1", ModifierKind.EXACT)))
            ObservationSession(id, "case", null, listOf(p), listOf(ObservationRevision(id,1,ObservationContext(1),listOf(obs),emptyList())))
        }
        for (size in listOf(0,10000)) {
            val ws = base.copy(observations = ObservationBook(prior.take(size)))
            ws.observations.index
            for (count in listOf(10,100,1000)) {
                lateinit var edits: List<ReviewedCandidate>
                val prep = measureNanoTime {
                    edits = candidates.take(count).map { c ->
                        ReviewedCandidate(c, RecognitionEdit(c.draft(c.alternatives.single()).copy(timeConfirmed = true), c.source.ref.entryId))
                    }
                }
                lateinit var next: Workspace
                val commit = measureNanoTime { next = ws.confirmCandidates("case", edits) }
                val index = measureNanoTime {
                    assertEquals(count + size, next.observations.index.byId.size)
                    assertSame(next.observations.index, next.observations.index)
                }
                var writes = 0
                val encode = measureNanoTime {
                    ObservationStorage.changed(ws.observations, next.observations) { _, s -> ObservationStorage.encode(s); writes++ }
                }
                assertEquals(count, writes)
                println("LW_CONFIRM prior=$size batch=$count prep_us=" + prep/1000 + " confirm_us=" + commit/1000 +
                    " index_us=" + index/1000 + " encode_us=" + encode/1000)
            }
        }
    }
}
