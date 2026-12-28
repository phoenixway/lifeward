package app.john.clinical.model

import java.util.UUID

internal data class SavedJournalBlock(val entryId: String, val id: String, val order: Int, val block: JournalBlock)

internal fun JournalEntry.savedBlocks(): List<SavedJournalBlock> {
    val parsed = parseJournal(markdown, syntaxVersion)
    val ids = requireNotNull(blockIds)
    require(ids.size == parsed.size && ids.none { it.isBlank() } && ids.toSet().size == ids.size)
    return parsed.mapIndexed { order, block -> SavedJournalBlock(id, ids[order], order, block) }
}

internal fun JournalEntry.validateBlocks() {
    if (syntaxVersion != JournalSyntax.LEGACY || blockIds != null) savedBlocks()
    require(!reviewMoved || reviewEntry)
    val ids = blockIds.orEmpty().toSet()
    val flags = reviewBlocks.orEmpty()
    require(flags.distinct().size == flags.size && flags.all { it in ids })
}

// Match against the last committed text, never against positions from an intermediate draft.
internal fun JournalEntry.withBlockIds(previous: JournalEntry?): JournalEntry {
    if (syntaxVersion == JournalSyntax.LEGACY && previous?.blockIds == null) {
        require(previous == null || previous.syntaxVersion == JournalSyntax.LEGACY)
        return copy(blockIds = null)
    }
    require(syntaxVersion != JournalSyntax.LEGACY || previous?.syntaxVersion == JournalSyntax.LEGACY)
    val base = previous?.takeIf { it.syntaxVersion == syntaxVersion && it.blockIds != null }
    if (base != null && base.markdown == markdown) return copy(blockIds = base.blockIds)
    val old = base?.savedBlocks().orEmpty()
    val next = parseJournal(markdown, syntaxVersion)
    val matched = arrayOfNulls<SavedJournalBlock>(next.size)
    val used = mutableSetOf<String>()

    fun matchUnique(key: (JournalBlock) -> String) {
        val before = old.groupBy { key(it.block) }
        val after = next.indices.groupBy { key(next[it]) }
        for ((value, indices) in after) {
            val i = indices.singleOrNull() ?: continue
            val candidate = before[value]?.singleOrNull() ?: continue
            if (value.isNotBlank() && matched[i] == null && used.add(candidate.id)) matched[i] = candidate
        }
    }
    matchUnique { it.rawText }
    matchUnique { it.content } // A change of marker alone, including a change of type.

    // Only accept an edit in a one-to-one gap bounded by the same unchanged neighbours.
    val oldCounts = old.groupingBy { it.block.content }.eachCount()
    val newCounts = next.groupingBy { it.content }.eachCount()
    val ids = next.mapIndexed { i, block ->
        matched[i]?.id ?: run {
            val left = if (i == 0) -1 else matched[i - 1]?.order
            val right = if (i == next.lastIndex) old.size else matched[i + 1]?.order
            val candidate = if (left != null && right == left + 2) old.getOrNull(left + 1) else null
            candidate?.takeIf {
                it.id !in used && oldCounts[it.block.content] == 1 && newCounts[block.content] == 1 &&
                    looksLikeEdit(it.block.content, block.content)
            }?.id ?: UUID.randomUUID().toString()
        }
    }
    return copy(blockIds = ids)
}

private fun looksLikeEdit(before: String, after: String): Boolean {
    val prefix = before.commonPrefixWith(after).length
    val suffix = before.drop(prefix).commonSuffixWith(after.drop(prefix)).length
    val shared = prefix + suffix
    return shared >= 2 && shared >= maxOf(before.length, after.length) / 2
}
