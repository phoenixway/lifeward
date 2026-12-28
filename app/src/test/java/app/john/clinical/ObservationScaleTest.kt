package app.john.clinical

import app.john.clinical.data.ObservationStorage
import app.john.clinical.data.WorkspaceBackup
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import kotlin.system.measureNanoTime
import org.junit.Assert.*
import org.junit.Test

class ObservationScaleTest {
    private val parameters = (1..3).map { Parameter("Поле $it", ValueKind.INTEGER) }
    private val compound = Parameter("Разом", ValueKind.COMPOSITE, parts = parameters.map { Component(it.version) })
    private val catalog = ParameterCatalog(parameters + compound)
    private val base = Workspace(cases = listOf(ClinicalCase("test", "Тест", "")), catalog = catalog)
    private fun input(p: Parameter, time: Long): ObservationDraft {
        val roots = listOf(p.version)
        return ObservationDraft("test", roots, ObservationContext(time),
            inputs = catalog.versions.fields(roots).associate { it.key to FieldInput("123") })
    }

    private fun sample(count: Int) {
        val first = base.record(input(parameters.first(), 1), 1).observations.sessions.single()
        val rows = (1..count).map { i ->
            val revision = first.current.copy(operation = "session$i", savedAt = i.toLong(),
                context = ObservationContext(i.toLong()), values = listOf(first.current.values.single().copy(id = "value$i")))
            ObservationSession(revision.operation, "test", null, first.roots, listOf(revision))
        }
        val ws = base.copy(observations = ObservationBook(rows))
        val index = ws.observations.index
        val bytes = rows.sumOf { ObservationStorage.encode(it).size.toLong() }
        val last = measureNanoTime {
            repeat(1000) { assertEquals(count.toLong(), index.latest("test", parameters.first().id, catalog)?.timestamp) }
        }
        val history = measureNanoTime { assertEquals(count, index.history("test", parameters.first().id, catalog).size) }
        fun add(data: Workspace, p: Parameter): Workspace {
            val next = data.record(input(p, count + 1L), count + 1L)
            next.observations.index
            var writes = 0
            ObservationStorage.changed(data.observations, next.observations) { _, row ->
                assertTrue(ObservationStorage.encode(row).isNotEmpty())
                writes++
            }
            assertEquals(1, writes)
            return next
        }
        val single = measureNanoTime { add(ws, parameters.first()) }
        val multi = measureNanoTime { add(ws, compound) }
        val series = measureNanoTime {
            var current = ws
            repeat(5) { current = add(current, compound) }
            assertEquals(count + 5, current.observations.sessions.size)
        }
        val output = ByteArrayOutputStream()
        val export = measureNanoTime { WorkspaceBackup.write(ws, output) }
        val input = output.toByteArray()
        val restore = measureNanoTime { assertEquals(ws, WorkspaceBackup.read(input.inputStream())) }
        println("LW_BENCH n=$count bytes=$bytes backup=${input.size} add_us=${single/1000} composite_us=${multi/1000} " +
            "five_us=${series/1000} latest_ns=${last/1000} history_us=${history/1000} " +
            "export_ms=${export/1000000} restore_ms=${restore/1000000}")
    }

    @Test fun snapshotAndRowCostsOnJvm() {
        for (count in listOf(1000, 10000, 50000)) sample(count)
    }
}
