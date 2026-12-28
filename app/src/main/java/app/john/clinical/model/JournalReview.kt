package app.john.clinical.model

import java.util.UUID

internal val JournalEntry.needsReview get() = reviewEntry || !reviewBlocks.isNullOrEmpty()

// Read the flags from the committed entry, never from a stale draft.
internal fun JournalEntry.keepReview(mark: Boolean = false): JournalEntry {
    val available = blockIds.orEmpty().toSet()
    val retained = reviewBlocks.orEmpty().filter { it in available }
    val lost = retained.size != reviewBlocks.orEmpty().size
    return copy(
        reviewEntry = mark || reviewEntry || lost,
        reviewMoved = reviewMoved || lost,
        reviewBlocks = retained.ifEmpty { null },
    )
}

internal fun JournalEntry.markEntry(mark: Boolean) = copy(reviewEntry = mark, reviewMoved = mark && reviewMoved)

internal fun JournalEntry.markBlocks(orders: Set<Int>, mark: Boolean): JournalEntry {
    // Older records acquire addresses on demand, without activating the new grammar.
    val ids = blockIds ?: parseJournal(markdown, syntaxVersion).map { UUID.randomUUID().toString() }
    if (orders.isEmpty() || orders.any { it !in ids.indices }) return this
    val selected = orders.map { ids[it] }.toSet()
    val flags = reviewBlocks.orEmpty().toSet()
    val updated = if (mark) flags + selected else flags - selected
    return copy(blockIds = ids, reviewBlocks = updated.toList().ifEmpty { null })
}

internal fun Workspace.reviewJournalEntry(
    source: JournalEntry, mark: Boolean, orders: Set<Int>? = null,
): Workspace = copy(journalEntries = journalEntries.map { entry ->
    if (entry.id != source.id || entry.caseId != source.caseId) entry
    else if (orders == null) entry.markEntry(mark)
    else {
        require(entry.markdown == source.markdown && entry.syntaxVersion == source.syntaxVersion &&
            (source.blockIds == null || entry.blockIds == source.blockIds))
        entry.markBlocks(orders, mark)
    }
})

internal data class JournalFilter(
    val types: Set<String> = emptySet(),
    val review: Boolean = false,
    val tag: String? = null,
) {
    val active get() = review || types.isNotEmpty() || tag != null

    // null excludes the entry. An empty list shows the entire original document.
    fun fragments(entry: JournalEntry): List<Int>? {
        if (tag != null && tag.lowercase() !in entry.allTags()) return null
        if (review && !entry.needsReview) return null
        val onlyMarked = review && !entry.reviewEntry
        if (!onlyMarked && types.isEmpty()) return emptyList()
        val marked = entry.reviewBlocks.orEmpty().toSet()
        val blocks = parseJournal(entry.markdown, entry.syntaxVersion)
        return blocks.indices.filter { i ->
            (types.isEmpty() || blocks[i].type.id in types) &&
                (!onlyMarked || entry.blockIds?.getOrNull(i) in marked)
        }.ifEmpty { null }
    }
}

internal enum class BlockOperation(val title: String, val multiple: Boolean = true) {
    CONTINUE("Продовжити"),
    USE("Використати"),
    RECOGNIZE("Розпізнати спостереження"),
    LINK("Пов’язати", false),
    HISTORY("Пов’язана історія", false),
    COPY("Копіювати зміст"),
    COPY_SOURCE("Копіювати з розміткою"),
    EDIT("Редагувати", false),
    CHANGE("Змінити тип"),
    PLAIN(JournalSyntax.plain.label),
    MARK("До опрацювання"),
    UNMARK("Зняти позначку опрацювання");

    fun available(entry: JournalEntry, selected: List<JournalBlock>, markedCount: Int): Boolean {
        if (selected.isEmpty() || (!multiple && selected.size > 1)) return false
        return when (this) {
            CONTINUE, USE, LINK -> selected.all { it.content.isNotBlank() }
            HISTORY -> entry.blockIds != null
            MARK -> markedCount < selected.size
            UNMARK -> markedCount > 0
            CHANGE -> entry.syntaxVersion == JournalSyntax.CURRENT && selected.none { it.fenced }
            PLAIN -> selected.any { it.type != JournalSyntax.plain }
            else -> true
        }
    }
}

internal fun JournalEntry.copyBlocks(orders: Set<Int>, source: Boolean): String {
    val editing = JournalEditing(markdown, syntaxVersion)
    val selected = editing.blocks.filterIndexed { order, _ -> order in orders }
    return buildString {
        selected.forEachIndexed { index, block ->
            if (index > 0) append('\n')
            if (!source) append(block.content) else {
                append(block.rawText)
                val close = editing.terminator(block)
                if (close != null) append(markdown, block.sourceRange.last + 1, close.last + 1)
                else if (block.kind == JournalSyntaxKind.MULTILINE &&
                    selected.getOrNull(index + 1)?.kind == JournalSyntaxKind.PLAIN) append("\n***")
            }
        }
    }
}
