package app.john.clinical.model

import java.math.BigDecimal

/** Current corrected history, ordered by event time. Never substitute the entry time. */
internal data class ReadingPoint(
    val session: ObservationSession, val row: Observation, val parameter: Parameter, val at: Long,
) {
    val exact: BigDecimal? = row.value.number?.takeIf {
        row.value.status == ValueStatus.VALUE && it.modifier == ModifierKind.EXACT &&
            parameter.behavior in listOf(TemporalBehavior.MEASUREMENT, TemporalBehavior.STATE)
    }?.lower?.replace(',', '.')?.replace('−', '-')?.toBigDecimalOrNull()

    fun difference(previous: ReadingPoint): BigDecimal? {
        if (previous.at >= at || parameter.version != previous.parameter.version ||
            session.current.context.precision != TimePrecision.EXACT ||
            previous.session.current.context.precision != TimePrecision.EXACT) return null
        return (exact ?: return null) - (previous.exact ?: return null)
    }
}

internal data class TrendEvent(val at: Long, val kind: String, val body: String, val executionId: String? = null, val assessment: Boolean = false) {
    val execution get() = executionId != null && !assessment
}

internal class ReadingTrack(val points: List<ReadingPoint>) {
    // Equal timestamps are a group. Their insertion order does not establish a trend.
    private fun bound(time: Long, inclusive: Boolean): Int {
        var low = 0
        var high = points.size
        while (low < high) {
            val mid = (low + high) ushr 1
            val at = points[mid].at
            if (at < time || inclusive && at == time) low = mid + 1 else high = mid
        }
        return low
    }

    fun through(time: Long, inclusive: Boolean = true): List<ReadingPoint> {
        val end = bound(time, inclusive)
        if (end == 0) return emptyList()
        return points.subList(bound(points[end - 1].at, false), end)
    }

    fun window(start: Long, end: Long) = points.subList(bound(start, false), bound(end, true))

    // Reduce only drawing work. Never use these representatives for cursor values or deltas.
    fun preview(start: Long, end: Long, columns: Int = 360): List<ReadingPoint> {
        val rows = window(start, end)
        if (rows.size <= 3 * columns) return rows
        val version = rows.first().parameter.version
        val mixed = rows.any { it.parameter.version != version }
        val buckets = rows.groupBy {
            if (end == start) 0 else (((it.at-start).toDouble()/(end-start))*columns).toInt().coerceAtMost(columns-1)
        }
        return buckets.values.flatMap { bucket ->
            val exact = bucket.filter { it.exact != null && it.session.current.context.precision == TimePrecision.EXACT }
            listOfNotNull(exact.minByOrNull { it.exact!! }, exact.maxByOrNull { it.exact!! },
                bucket.firstOrNull { it.exact == null || it.session.current.context.precision != TimePrecision.EXACT })
                .distinctBy { it.row.id }
        } + if (mixed) listOf(rows.first(), rows.first { it.parameter.version != version }) else emptyList()
    }
}

internal class CaseTrends(data: Workspace, caseId: String) {
    private val sessions = data.observations.index.byCase[caseId].orEmpty().filterNot { it.current.void }
    val undated = sessions.filter { it.current.context.observedAt == null }
    private val executions = data.domain.executions.filter { it.caseId == caseId && it.voidedAt == null }
    val undatedActions = executions.filter { it.occurredAt == null }
    val tracks = buildMap<String, MutableList<ReadingPoint>> {
        for (session in sessions.asReversed()) {
            val time = session.current.context.observedAt ?: continue
            for (row in session.current.values) {
                val p = data.catalog.versions.getValue(row.version)
                getOrPut(p.id) { mutableListOf() }.add(ReadingPoint(session, row, p, time))
            }
        }
    }.mapValues { ReadingTrack(it.value) }

    val events = buildList {
        for (track in tracks.values) for (point in track.points) {
            if (point.parameter.behavior != TemporalBehavior.INTERVAL) continue
            add(TrendEvent(point.at, "Початок інтервалу", point.parameter.name))
            point.row.end?.let { add(TrendEvent(it, "Завершення інтервалу", point.parameter.name)) }
        }
        for (execution in executions) {
            add(TrendEvent(execution.occurredAt ?: continue, "Виконано", execution.title, execution.id))
        }
        val validExecutions = executions.associateBy { it.id }
        for (plan in data.domain.effects) {
            if (plan.caseId != caseId) continue
            val event = validExecutions[plan.executionId] ?: continue
            for (review in plan.history) {
                val changed = review.executionTime != event.occurredAt || review.revisions.any {
                    data.observations.index.revisions[it]?.current?.operation != it
                }
                val label = if (changed) "Оцінка · джерела змінилися" else "Оцінка · час внесення"
                add(TrendEvent(review.savedAt, label, event.title + " · " + plan.expectation +
                    "\n" + review.verdict.label + " · " + review.note, event.id, assessment = true))
            }
        }
        for (entry in data.journalEntries) {
            if (entry.caseId != caseId) continue
            for (block in parseJournal(entry.markdown, entry.syntaxVersion)) {
                if (!block.fenced && block.type.id in setOf("decision", "outcome", "conclusion", "reminder"))
                    add(TrendEvent(entry.occurredAt, block.type.label + " · час запису", block.content))
            }
        }
        val titles = data.challenges.associate { it.id to it.title }
        for (v in data.domain.versions) {
            if (v.subject.caseId != caseId || v.changedAt == null) continue
            val title = titles[v.subject.id]?.let { " · $it" }.orEmpty()
            add(TrendEvent(v.changedAt, v.subject.kind.label + title + " · редакція", v.body))
        }
    }.sortedByDescending { it.at }

    val moments = buildSet {
        tracks.values.forEach { track -> track.points.forEach { add(it.at) } }
        events.forEach { add(it.at) }
    }.sorted()

    fun between(a: Long, b: Long) = events.filter { it.at > minOf(a,b) && it.at <= maxOf(a,b) }

    fun nearest(time: Long): Long {
        val i = moments.binarySearch(time)
        if (i >= 0) return moments[i]
        val right = -i - 1
        if (right == 0) return moments.first()
        if (right == moments.size) return moments.last()
        return if (time - moments[right-1] <= moments[right] - time) moments[right-1] else moments[right]
    }
}
