package app.john.clinical.model

import kotlinx.serialization.Serializable

// Offsets are relative to the immutable BlockSnapshot.content. End is exclusive.
@Serializable
data class RecognitionTrace(
    val start: Int, val end: Int, val rule: String, val method: String, val corrected: Boolean,
)

@Serializable
data class RecognitionDecision(val caseId: String, val entryId: String, val rejected: Boolean)

// No journal quotes in preferences. Hydrate the draft only against the exact candidate.
@Serializable
internal data class RecognitionEdit(
    val draft: ObservationDraft, val entryId: String, val alternative: Int = 0, val reviewed: Boolean = false,
    val blockId: String? = null,
) {
    fun detached() = copy(draft = draft.copy(sources = emptyList()))
    fun restore(candidate: ObservationCandidate) = copy(draft = draft.copy(sources = listOf(candidate.source))).also {
        require(entryId == candidate.source.ref.entryId && draft.operation == candidate.id && draft.caseId == candidate.source.caseId)
    }
}

internal data class ReviewedCandidate(val candidate: ObservationCandidate, val edit: RecognitionEdit)
internal data class Registration(val session: ObservationSession? = null, val conflict: String? = null)

// Index only the requested blocks. Different non-overlapping occurrences remain independent.
internal class RecognitionHistory(private val data: Workspace) {
    private val index = data.observations.index
    private class Prior {
        val positions = java.util.TreeMap<Int, Pair<Int, ObservationSession>>()
        val manual = mutableMapOf<String, ObservationSession>()
        var changed: ObservationSession? = null
    }
    private val cache = mutableMapOf<BlockSnapshot, Prior>()

    fun registration(c: ObservationCandidate): Registration {
        index.byId[c.id]?.let {
            require(it.caseId == c.source.caseId && it.history.first().recognition != null)
            return Registration(it)
        }
        val prior = cache.getOrPut(c.source) {
            val old = Prior()
            for (s in index.byBlock[c.source.ref].orEmpty()) {
                if (s.caseId != c.source.caseId) continue
                val first = s.history.first()
                val trace = first.recognition
                when {
                    c.source !in s.current.sources -> old.changed = s
                    trace != null && first.sources.singleOrNull() == c.source ->
                        old.positions[trace.start] = trace.end to s
                    else -> for (version in s.roots) old.manual[data.catalog.versions.getValue(version).id] = s
                }
            }
            old
        }
        val overlap = prior.positions.floorEntry(c.range.last)
        if (overlap != null && overlap.value.first > c.range.first) {
            if (overlap.key == c.range.first && overlap.value.first == c.range.last + 1)
                return Registration(overlap.value.second)
            return Registration(overlap.value.second, "Частину фрагмента вже структуровано")
        }
        prior.changed?.let { return Registration(it, "Джерело змінено після реєстрації") }
        c.alternatives.firstNotNullOfOrNull { prior.manual[it.parameter.id] }?.let {
            return Registration(it, "Параметр уже внесено вручну з цього блока")
        }
        return Registration()
    }
}

internal fun Workspace.decide(c: ObservationCandidate, rejected: Boolean?): Workspace {
    val entry = journalEntries.single { it.id == c.source.ref.entryId && it.caseId == c.source.caseId }
    require(documentKey(entry) == c.document)
    val decisions = if (rejected == null) recognitionDecisions - c.id
        else recognitionDecisions + (c.id to RecognitionDecision(entry.caseId, entry.id, rejected))
    return copy(recognitionDecisions = decisions)
}

internal fun Workspace.confirmCandidates(
    caseId: String, selected: List<ReviewedCandidate>, now: Long = System.currentTimeMillis(),
): Workspace {
    require(selected.isNotEmpty() && cases.any { it.id == caseId && it.archivedAt == null })
    val entries = selected.mapTo(hashSetOf()) { it.candidate.source.ref.entryId }
    val addressed = if (journalEntries.any { it.id in entries && it.blockIds == null })
        copy(journalEntries = journalEntries.map { if (it.id in entries) it.recognitionEntry() else it }) else this
    val journal = JournalIndex(addressed)
    val documents = mutableMapOf<String, String>()
    val history = RecognitionHistory(this)
    val pending = mutableListOf<ObservationSession>()
    val ranges = mutableMapOf<BlockRef, Int>()
    val seen = mutableMapOf<String, ReviewedCandidate>()
    val sorted = selected.groupBy { it.candidate.source.ref }.values.flatMap { group -> group.sortedBy { it.candidate.range.first } }
    for ((c, edit) in sorted) {
        val d = edit.draft
        require(c.source.caseId == caseId && d.caseId == caseId && d.operation == c.id &&
            d.editing == null && d.base == null && d.sources == listOf(c.source))
        if (c.id in seen) {
            require(seen[c.id] == ReviewedCandidate(c, edit))
            continue
        }
        seen[c.id] = ReviewedCandidate(c, edit)
        val ref = c.source.ref
        val entry = requireNotNull(journal.entries[ref.entryId]) { "Запис видалено" }
        require(documents.getOrPut(entry.id) { documentKey(entry) } == c.document &&
            journal.current(caseId, ref) == c.source && entry.markdown.substring(c.documentRange) == c.fragment) { "Джерело змінилося. Розпізнайте повторно." }
        require(c.range.first >= (ranges[ref] ?: 0) && c.range.last < c.source.content.length && !c.range.isEmpty())
        ranges[ref] = c.range.last + 1
        if (c.id in observations.index.byId) {
            require(history.registration(c).session?.caseId == caseId)
            continue
        }
        require(c.id !in recognitionDecisions) { "Спершу поверніть відкладену або відхилену пропозицію" }
        val proposal = c.alternatives[edit.alternative]
        require(c.rules == catalog.recognizer.catalogKey && c.alternatives.all { catalog.latest[it.parameter.id] == it.parameter }) {
            "Словник змінився. Розпізнайте повторно."
        }
        val previous = history.registration(c)
        require(previous.session == null || previous.conflict != null) { "Уже зареєстровано" }
        require((c.clear && previous.conflict == null) || edit.reviewed) { "Перевірте неоднозначні дані окремо" }
        require(d.roots.size == 1 && d.series == c.series?.let { recognitionKey(it, d.roots.single()) })
        val trace = RecognitionTrace(c.range.first, c.range.last + 1, proposal.rule, proposal.quality.name,
            d.inputs != proposal.inputs || d.roots.single() != proposal.parameter.version)
        val session = addressed.prepareSession(d, now, historic = false, repeatSource = true, void = false,
            journal = journal, trace = trace)
        if (session != null) pending += session
    }
    if (pending.isEmpty()) return this
    return addressed.copy(observations = ObservationBook(observations.sessions + pending),
        recognitionDecisions = recognitionDecisions - seen.keys)
}
