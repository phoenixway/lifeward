package app.john.clinical.model

import java.security.MessageDigest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Keep only addresses and revision fingerprints in the Android saved state.
internal data class BlockPick(val ref: BlockRef, val revision: String)

internal fun BlockSnapshot.pick(): BlockPick {
    val bytes = MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(this).toByteArray())
    return BlockPick(ref, bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') })
}

internal fun List<BlockPick>.toggleGroup(group: List<BlockPick>): List<BlockPick> {
    if (group.isEmpty()) return this
    val refs = group.mapTo(hashSetOf()) { it.ref }
    val remaining = filterNot { it.ref in refs }
    return if (toSet().containsAll(group)) remaining else remaining + group.distinctBy { it.ref }
}

internal fun JournalIndex.resolvePicks(caseId: String, picks: List<BlockPick>): List<BlockSnapshot>? {
    if (picks.distinctBy { it.ref }.size != picks.size) return null
    return picks.map { pick ->
        val q = current(caseId,pick.ref) ?: return null
        if (q.pick() != pick || q.content.isBlank()) return null
        q
    }
}

internal fun Workspace.markSelection(caseId: String, sources: List<BlockSnapshot>, mark: Boolean): Workspace {
    val index = JournalIndex(this)
    requireSources(caseId,sources,index)
    val orders = sources.groupBy { it.ref.entryId }.mapValues { (_,rows) ->
        rows.mapTo(hashSetOf()) { requireNotNull(index.block(caseId,it.ref)).order }
    }
    return copy(journalEntries = journalEntries.map { e ->
        orders[e.id]?.let { e.markBlocks(it,mark) } ?: e
    })
}

internal fun JournalEntry.matchingBlocks(filter: JournalFilter, query: String): List<Int>? {
    val allowed = filter.fragments(this) ?: return null
    val term = query.trim()
    if (term.isEmpty() || title.contains(term,true) || allTags().any { it.contains(term,true) }) return allowed
    val blocks = parseJournal(markdown,syntaxVersion)
    return allowed.ifEmpty { blocks.indices.toList() }.filter { i ->
        blocks[i].content.contains(term,true) || blocks[i].type.label.contains(term,true)
    }.ifEmpty { null }
}
