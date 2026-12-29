package app.john.clinical.model

import kotlinx.serialization.Serializable

enum class TimePrecision(val label: String) { EXACT("Точно"), APPROXIMATE("Приблизно"), UNKNOWN("Час невідомий") }
enum class InformationSource(val label: String) {
    UNKNOWN("Не вказано"), DIRECT("Власне спостереження"), DEVICE("Прилад"), PERSON("Повідомлення"),
    DOCUMENT("Документ"), OTHER("Інше")
}

@Serializable
data class ObservationContext(
    val observedAt: Long?,
    val precision: TimePrecision = TimePrecision.EXACT,
    val source: InformationSource = InformationSource.UNKNOWN,
    val method: String = "",
    val tags: List<String> = emptyList(),
    val comment: String = "",
    val note: String = "",
) {
    companion object {
        fun ago(minutes: Int, now: Long = System.currentTimeMillis()) = ObservationContext(now - minutes * 60_000L)
    }
}

// A root identifies one independent parameter or one composite within a session.
@Serializable
data class Observation(
    val id: String,
    val root: String,
    val version: String,
    val value: ObservationValue,
    val end: Long? = null,
)

@Serializable
data class ObservationRevision(
    val operation: String,
    val savedAt: Long,
    val context: ObservationContext,
    val values: List<Observation>,
    val sources: List<BlockSnapshot>,
    val reason: String = "",
    val void: Boolean = false,
    val recognition: RecognitionTrace? = null,
)

@Serializable
data class ObservationSession(
    val id: String,
    val caseId: String,
    val series: String?,
    val roots: List<String>,
    val history: List<ObservationRevision>,
) {
    val current get() = history.last()
    val recordedAt get() = history.first().savedAt
    val timestamp get() = current.context.observedAt ?: recordedAt
    fun group(root: String) = current.values.filter { it.root == root }
    fun summary(catalog: ParameterCatalog, revision: ObservationRevision = current): String {
        val versions = catalog.versions
        return revision.values.groupBy { it.root }.map { (root, values) ->
            val parent = versions.getValue(root)
            val prefix = if (parent.kind == ValueKind.COMPOSITE) parent.name + " · " else ""
            prefix + values.joinToString(" · ") { row ->
                val p = versions.getValue(row.version)
                p.shortName.ifBlank { p.name } + " " + row.value.display(p)
            }
        }.joinToString("\n")
    }
}

data class ObservationField(val root: Parameter, val parameter: Parameter, val required: Boolean) {
    val key get() = root.version + "/" + parameter.version
}

internal fun Map<String, Parameter>.fields(roots: List<String>): List<ObservationField> {
    require(roots.isNotEmpty() && roots.distinct().size == roots.size)
    return roots.flatMap { version ->
        val p = getValue(version)
        if (p.parts.isEmpty()) listOf(ObservationField(p, p, false))
        else p.parts.map { ObservationField(p, getValue(it.version), it.required) }
    }
}

@Serializable
data class ObservationDraft(
    val caseId: String,
    val roots: List<String>,
    val context: ObservationContext = ObservationContext.ago(0),
    val inputs: Map<String, FieldInput> = emptyMap(),
    val sources: List<BlockSnapshot> = emptyList(),
    val series: String? = null,
    val editing: String? = null,
    val base: String? = null,
    val reason: String = "",
    val operation: String = observationId(),
    val timeConfirmed: Boolean = true,
) {
    fun next(now: Long) = ObservationDraft(caseId, roots, ObservationContext.ago(0, now),
        series = series ?: operation)

    fun historical(catalog: ParameterCatalog): Boolean {
        val latest = catalog.latest
        return catalog.versions.fields(roots).any {
            latest[it.root.id] != it.root || latest[it.parameter.id] != it.parameter ||
                it.root.id in catalog.archived || it.parameter.id in catalog.archived
        }
    }

    internal fun values(versions: Map<String, Parameter>, previous: ObservationSession?): List<Observation> {
        val fields = versions.fields(roots)
        require(fields.map { it.key }.containsAll(inputs.keys))
        val ids = previous?.history.orEmpty().flatMap { it.values }.associateBy { it.root to it.version }
        val rows = fields.mapNotNull { field ->
            val input = inputs[field.key] ?: return@mapNotNull null
            val p = field.parameter
            val value = input.value(p)
            require(value != null || input.end == null) { "Введіть значення для інтервалу" }
            if (value == null) return@mapNotNull null
            val key = field.root.version to p.version
            Observation(ids[key]?.id ?: observationId(), key.first, key.second, value, input.end)
        }
        require(rows.isNotEmpty()) { "Введіть значення або вкажіть статус" }
        return rows
    }
}

internal fun ObservationSession.correctDraft() = ObservationDraft(
    caseId, roots, current.context, current.values.associate { it.root + "/" + it.version to it.value.input(it.end) },
    current.sources, series, id, current.operation,
)

internal fun ObservationSession.repeatDraft(catalog: ParameterCatalog, now: Long = System.currentTimeMillis()): ObservationDraft {
    val versions = catalog.versions
    return ObservationDraft(caseId, catalog.resolve(roots.map { versions.getValue(it).id }), ObservationContext.ago(0, now))
}

private fun ObservationRevision.validateValues(
    fields: List<ObservationField>, contexts: List<String>, now: Long,
) {
    val time = context.observedAt
    require((time == null) == (context.precision == TimePrecision.UNKNOWN))
    require(time == null || time <= now) { "Спостереження в майбутньому. Уточніть час." }
    require(context.tags.distinct() == context.tags && contexts.containsAll(context.tags))
    require(values.isNotEmpty())
    val present = values.associateBy { it.root to it.version }
    val roots = values.mapTo(hashSetOf()) { it.root }
    val ordered = fields.mapNotNull { field ->
        val p = field.parameter
        val row = present[field.root.version to p.version]
        if (row == null) {
            require(!field.required || field.root.version !in roots) { "Заповніть ${p.name} або вкажіть статус" }
            return@mapNotNull null
        }
        require(row.id.isNotBlank() && row.value.input(row.end).value(p) == row.value)
        if (p.behavior == TemporalBehavior.INTERVAL) {
            require(time != null) { "Укажіть початок інтервалу" }
            require(row.end == null || row.end in time..now) { "Перевірте завершення інтервалу" }
        } else require(row.end == null)
        row
    }
    require(ordered == values)
}

internal fun Workspace.record(
    draft: ObservationDraft, now: Long = System.currentTimeMillis(), historic: Boolean = false,
    repeatSource: Boolean = false, void: Boolean = false,
): Workspace {
    val session = prepareSession(draft, now, historic, repeatSource, void) ?: return this
    return copy(observations = observations.put(session))
}

internal fun Workspace.prepareSession(
    draft: ObservationDraft, now: Long, historic: Boolean, repeatSource: Boolean, void: Boolean,
    journal: JournalIndex? = null, trace: RecognitionTrace? = null,
): ObservationSession? {
    val index = observations.index
    val committed = index.revisions[draft.operation]
    if (committed != null) {
        require(committed.caseId == draft.caseId && committed.id == (draft.editing ?: draft.operation))
        return null
    }
    require(draft.timeConfirmed) { "Підтвердьте або уточніть час" }
    val before = draft.editing?.let { index.byId.getValue(it) }
    require(before?.current?.operation == draft.base && before?.current?.void != true) { "Спостереження змінилося" }
    require(!void || before != null)
    if (before != null) require(before.caseId == draft.caseId && before.roots == draft.roots && before.series == draft.series)
    else require(historic || !draft.historical(catalog)) { "Змінилося визначення параметра" }
    val newSources = draft.sources.filterNot { it in before?.current?.sources.orEmpty() }
    requireSources(draft.caseId, newSources, journal)
    require(draft.sources.distinctBy { it.ref }.size == draft.sources.size)
    require(repeatSource || newSources.none { index.byBlock[it.ref].orEmpty().isNotEmpty() }) {
        "Джерело вже структуровано. Підтвердьте повторне використання."
    }
    val versions = catalog.versions
    val revision = if (void) requireNotNull(before).current.copy(operation = draft.operation, savedAt = now,
        void = true, reason = draft.reason) else ObservationRevision(draft.operation, now, draft.context,
        draft.values(versions, before), draft.sources, draft.reason, recognition = trace)
    revision.validateValues(versions.fields(draft.roots), catalog.contexts, now)
    require(draft.series == null || draft.series !in index.byId || index.byId.getValue(draft.series).series == draft.series)
    val series = draft.series?.let { index.bySeries[it]?.firstOrNull() }
    require(series == null || (series.caseId == draft.caseId && series.roots == draft.roots))
    val session = if (before == null) ObservationSession(draft.operation, draft.caseId, draft.series,
        draft.roots, listOf(revision)) else before.copy(history = before.history + revision)
    return session
}

@Serializable
data class ObservationBook(val sessions: List<ObservationSession> = emptyList()) {
    @delegate:kotlin.jvm.Transient
    internal val index by lazy { ObservationIndex(sessions) }

    internal fun put(session: ObservationSession): ObservationBook {
        val pos = index.positions[session.id]
        return ObservationBook(if (pos == null) sessions + session else sessions.toMutableList().apply { set(pos, session) })
    }

    internal fun remap(entryId: String, change: (BlockSnapshot) -> BlockSnapshot?): ObservationBook {
        if (entryId !in index.sourceEntries) return this
        return ObservationBook(sessions.map { session ->
            if (session.history.none { rev -> rev.sources.any { it.ref.entryId == entryId } }) session
            else session.copy(history = session.history.map { rev ->
                val sources = rev.sources.mapNotNull { if (it.ref.entryId == entryId) change(it) else it }
                rev.copy(sources = sources, recognition = rev.recognition?.takeIf { sources.isNotEmpty() })
            })
        })
    }
}

internal class ObservationIndex(rows: List<ObservationSession>) {
    val byId = rows.associateBy { it.id }
    val positions = rows.indices.associateBy { rows[it].id }
    val revisions = buildMap<String, ObservationSession> {
        for (s in rows) for (r in s.history) put(r.operation, s)
    }
    val operations = revisions.keys
    val sourceEntries = rows.flatMapTo(hashSetOf()) { s -> s.history.flatMap { r -> r.sources.map { it.ref.entryId } } }
    val bySeries = rows.filter { it.series != null }.groupBy { requireNotNull(it.series) }
    val byCase = rows.sortedByDescending { it.timestamp }.groupBy { it.caseId }
    val byBlock = mutableMapOf<BlockRef, MutableList<ObservationSession>>()
    val byEntry = mutableMapOf<String, MutableList<ObservationSession>>()
    val byVersion = mutableMapOf<Pair<String, String>, MutableList<ObservationSession>>()
    val projected = mutableMapOf<String, MutableList<ObservationSession>>()

    init {
        for ((case, sessions) in byCase) for (session in sessions) {
            if (session.current.void) continue
            val refs = session.current.sources.filter { it.lost == null }.map { it.ref }
            if (refs.isEmpty()) projected.getOrPut(case) { mutableListOf() }.add(session)
            for (ref in refs) byBlock.getOrPut(ref) { mutableListOf() }.add(session)
            for (id in refs.map { it.entryId }.distinct()) byEntry.getOrPut(id) { mutableListOf() }.add(session)
            for (version in session.current.values.flatMap { listOf(it.root, it.version) }.distinct()) {
                byVersion.getOrPut(case to version) { mutableListOf() }.add(session)
            }
        }
    }

    fun history(caseId: String, parameterId: String, catalog: ParameterCatalog,
        from: Long = Long.MIN_VALUE, to: Long = Long.MAX_VALUE) =
        catalog.definitions.filter { it.id == parameterId }.flatMap { byVersion[caseId to it.version].orEmpty() }
            .distinctBy { it.id }.filter { it.timestamp in from..to }.sortedByDescending { it.timestamp }

    fun latest(caseId: String, parameterId: String, catalog: ParameterCatalog) =
        catalog.definitions.filter { it.id == parameterId }.mapNotNull { byVersion[caseId to it.version]?.firstOrNull() }
            .maxByOrNull { it.timestamp }

    fun active(caseId: String, catalog: ParameterCatalog) = catalog.definitions
        .filter { it.behavior == TemporalBehavior.INTERVAL }.flatMap { p ->
            byVersion[caseId to p.version].orEmpty().filter { session ->
                session.current.values.any { it.version == p.version && it.end == null && it.value.status == ValueStatus.VALUE }
            }
        }.distinctBy { it.id }
}

internal fun Workspace.validateObservations() {
    catalog.validate()
    validateEffects()
    val versions = catalog.versions
    val index = observations.index
    val journal = JournalIndex(this)
    require(recognitionDecisions.all { (key, decision) ->
        key.isNotBlank() && journal.entries[decision.entryId]?.caseId == decision.caseId
    })
    val caseIds = cases.mapTo(hashSetOf()) { it.id }
    val ids = hashSetOf<String>()
    for (entry in journalEntries) entry.observationRevision?.let {
        require(index.revisions[it]?.caseId == entry.caseId)
    }
    require(index.byId.size == observations.sessions.size)
    require(index.operations.size == observations.sessions.sumOf { it.history.size })
    for (s in observations.sessions) {
        require(s.id.isNotBlank() && s.caseId in caseIds && s.history.isNotEmpty() && s.history.first().operation == s.id)
        require(s.roots.map { versions.getValue(it).id }.distinct().size == s.roots.size)
        require(s.series == null || s.series.isNotBlank())
        val fields = versions.fields(s.roots)
        val keys = mutableMapOf<Pair<String, String>, String>()
        for ((i, revision) in s.history.withIndex()) {
            require(revision.operation.isNotBlank() && revision.savedAt >= 0)
            require(!revision.void || (i > 0 && i == s.history.lastIndex))
            revision.validateValues(fields, catalog.contexts, revision.savedAt)
            revision.recognition?.let { trace ->
                val source = revision.sources.single()
                require(trace.start >= 0 && trace.end in (trace.start + 1)..source.content.length)
            }
            for (value in revision.values) {
                val key = value.root to value.version
                val old = keys.put(key, value.id)
                require(if (old == null) ids.add(value.id) else old == value.id)
            }
            require(revision.sources.distinctBy { it.ref }.size == revision.sources.size)
            for (q in revision.sources) {
                require(q.content.isNotBlank() && JournalSyntax.typesV1.any { it.id == q.type })
                require(when (journal.state(s.caseId, q)) {
                    QuoteState.INVALID -> false
                    QuoteState.MISSING -> q.lost == LostBlock.DELETED
                    QuoteState.DELETED -> q.lost == LostBlock.ENTRY_DELETED
                    else -> true
                })
            }
        }
    }
    for ((id, series) in index.bySeries) {
        require(id !in index.byId || index.byId.getValue(id).series == id)
        require(series.all { it.caseId == series.first().caseId && it.roots == series.first().roots })
    }
}
