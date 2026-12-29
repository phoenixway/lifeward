package app.john.clinical.model

// The original block is the only stored copy. Its date is the journal date.
internal fun Workspace.unstructuredObservation(entry: JournalEntry, b: SavedJournalBlock): BlockSnapshot? {
    if (b.block.fenced || b.block.type.id != JournalSyntax.TEXT_OBSERVATION || b.block.content.isBlank()) return null
    val quote = entry.snapshot(b)
    val linked = observations.index.byBlock[quote.ref].orEmpty()
    return quote.takeUnless { linked.any { s -> s.caseId == entry.caseId && quote in s.current.sources } }
}

internal fun Workspace.textObservations(caseId: String): List<BlockSnapshot> =
    caseJournal(caseId).filter { it.syntaxVersion >= 2 && it.blockIds != null }.flatMap { entry ->
        entry.savedBlocks().mapNotNull { unstructuredObservation(entry,it) }
    }

internal sealed interface ReadingRow {
    val at: Long
    data class Note(val quote: BlockSnapshot): ReadingRow { override val at get() = quote.occurredAt }
    data class Session(val session: ObservationSession): ReadingRow { override val at get() = session.timestamp }
}

// Both inputs are already newest first.
internal fun mergeReadings(sessions: List<ObservationSession>, notes: List<BlockSnapshot>): List<ReadingRow> =
    buildList {
        var i = 0
        for (q in notes) {
            while (i < sessions.size && sessions[i].timestamp >= q.occurredAt) add(ReadingRow.Session(sessions[i++]))
            add(ReadingRow.Note(q))
        }
        while (i < sessions.size) add(ReadingRow.Session(sessions[i++]))
    }
