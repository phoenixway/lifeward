package app.john.clinical.model

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class BlockRef(val entryId: String, val blockId: String)

@Serializable
data class BlockSnapshot(
    val caseId: String,
    val ref: BlockRef,
    val type: String,
    val content: String,
    val occurredAt: Long,
    val lost: LostBlock? = null,
)

@Serializable
enum class LostBlock { DELETED, AMBIGUOUS, ENTRY_DELETED }

// Both endpoints reference immutable, shared versions in the quote pool.
@Serializable
data class JournalLink(
    val id: String,
    val caseId: String,
    val source: String,
    val target: String,
    val relation: String,
    val createdAt: Long,
)

@Serializable
data class JournalNetwork(
    val quotes: Map<String, BlockSnapshot> = emptyMap(),
    val links: List<JournalLink> = emptyList(),
) {
    internal fun retain(remaining: List<JournalLink>): JournalNetwork {
        val used = remaining.flatMapTo(mutableSetOf()) { listOf(it.source, it.target) }
        return JournalNetwork(quotes.filterKeys { it in used }, remaining)
    }

    internal fun edited(old: JournalEntry, next: JournalEntry): JournalNetwork {
        if (links.isEmpty() || old.blockIds == next.blockIds) return this
        val removed = old.blockIds.orEmpty().toSet() - next.blockIds.orEmpty().toSet()
        if (removed.isEmpty()) return this
        val added = next.blockIds.orEmpty().toSet() - old.blockIds.orEmpty().toSet()
        val loss = if (added.isEmpty()) LostBlock.DELETED else LostBlock.AMBIGUOUS
        return copy(quotes = quotes.mapValues { (_, quote) ->
            if (quote.ref.entryId == old.id && quote.ref.blockId in removed && quote.lost == null)
                quote.copy(lost = loss) else quote
        })
    }
}

internal enum class Relation(
    val id: String, val direct: String, val reverse: String,
    val symmetric: Boolean = false, val historical: Boolean = false,
) {
    RELATED("related_to", "Пов’язано з", "Пов’язано з", symmetric = true),
    REPLY("reply_to", "Відповідь на", "Відповіді", historical = true),
    BASIS("based_on", "Ґрунтується на", "Стало підставою для"),
    INTERPRETS("interprets", "Інтерпретує", "Інтерпретації"),
    ANSWERS("answers", "Відповідає на питання", "Відповіді на питання"),
    SUPPORTS("supports", "Підтримує", "Підтримується"),
    CONTRADICTS("contradicts", "Суперечить", "Суперечить", symmetric = true),
    IMPLEMENTS("implements", "Реалізує", "Реалізується через"),
    EXECUTION("execution_of", "Виконання заходу", "Виконання"),
    OUTCOME("outcome_of", "Спостереження за результатом", "Пов’язані результати"),
    REVISES("revises", "Переглядає", "Переглянуто в", historical = true),
    SUPERSEDES("supersedes", "Замінює", "Замінено на", historical = true);

    companion object {
        private val byId = entries.associateBy { it.id }
        fun get(id: String) = requireNotNull(byId[id])
    }
}

internal enum class QuoteState(val label: String) {
    CURRENT(""), CHANGED("Змінено"), MISSING("Блок видалено"), DELETED("Запис видалено"),
    AMBIGUOUS("Потрібне уточнення"), INVALID("Недійсне посилання")
}

internal data class Connection(
    val link: JournalLink, val here: BlockSnapshot, val other: BlockSnapshot, val outgoing: Boolean,
) {
    val label get() = Relation.get(link.relation).let { if (outgoing) it.direct else it.reverse }
}

internal fun JournalEntry.addressed() = if (blockIds != null) this else
    copy(blockIds = parseJournal(markdown, syntaxVersion).map { UUID.randomUUID().toString() })

internal fun JournalEntry.snapshot(block: SavedJournalBlock) = BlockSnapshot(
    caseId, BlockRef(id, block.id), block.block.type.id, block.block.content, occurredAt,
)

internal class JournalIndex(val data: Workspace) {
    val subjects by lazy { DomainIndex(data) }
    val entries = data.journalEntries.associateBy { it.id }
    private val cache = mutableMapOf<String, Map<String, SavedJournalBlock>>()
    private val network = data.journalNetwork
    val adjacent = buildMap<BlockRef, MutableList<Connection>> {
        for (link in network.links) {
            val from = requireNotNull(network.quotes[link.source])
            val to = requireNotNull(network.quotes[link.target])
            getOrPut(from.ref) { mutableListOf() }.add(Connection(link, from, to, true))
            getOrPut(to.ref) { mutableListOf() }.add(Connection(link, to, from, false))
        }
    }
    val byEntry = adjacent.keys.groupBy { it.entryId }

    fun block(caseId: String, ref: BlockRef): SavedJournalBlock? {
        val entry = entries[ref.entryId] ?: return null
        if (entry.caseId != caseId || entry.blockIds == null) return null
        return cache.getOrPut(entry.id) { entry.savedBlocks().associateBy { it.id } }[ref.blockId]
    }

    fun current(caseId: String, ref: BlockRef): BlockSnapshot? =
        block(caseId, ref)?.let { entries.getValue(ref.entryId).snapshot(it) }

    fun state(caseId: String, quote: BlockSnapshot): QuoteState {
        if (quote.caseId != caseId || quote.ref.entryId.isBlank() || quote.ref.blockId.isBlank()) return QuoteState.INVALID
        val entry = entries[quote.ref.entryId] ?: return QuoteState.DELETED
        if (entry.caseId != caseId || quote.lost == LostBlock.ENTRY_DELETED) return QuoteState.INVALID
        val now = current(caseId, quote.ref)
        if (now == null) return if (quote.lost == LostBlock.AMBIGUOUS) QuoteState.AMBIGUOUS else QuoteState.MISSING
        if (quote.lost != null) return QuoteState.INVALID
        return if (quote == now) QuoteState.CURRENT else QuoteState.CHANGED
    }

    // Expand a single frontier. The result contains one row per address, including historical endpoints.
    fun expand(seen: Set<BlockRef>): Set<BlockRef> = buildSet {
        addAll(seen)
        for (ref in seen) adjacent[ref].orEmpty().forEach { add(it.other.ref) }
    }

    fun validate() {
        subjects.validate(this)
        require(entries.size == data.journalEntries.size)
        val cases = data.cases.mapTo(mutableSetOf()) { it.id }
        val used = mutableSetOf<String>()
        val ids = mutableSetOf<String>()
        val unique = mutableSetOf<Triple<BlockRef, BlockRef, String>>()
        val next = mutableMapOf<BlockRef, MutableList<BlockRef>>()
        val degree = mutableMapOf<BlockRef, Int>()
        for ((key, q) in network.quotes) {
            require(key.isNotBlank() && q.caseId in cases && q.content.isNotBlank())
            require(JournalSyntax.typesV2.any { it.id == q.type })
            val valid = when (state(q.caseId, q)) {
                QuoteState.DELETED -> q.lost == LostBlock.ENTRY_DELETED
                QuoteState.MISSING -> q.lost == LostBlock.DELETED
                QuoteState.INVALID -> false
                else -> true
            }
            require(valid) { "Пошкоджене посилання на блок" }
        }
        for (edge in network.links) {
            require(edge.id.isNotBlank() && ids.add(edge.id) && edge.createdAt >= 0)
            val from = network.quotes.getValue(edge.source)
            val to = network.quotes.getValue(edge.target)
            require(edge.caseId == from.caseId && edge.caseId == to.caseId && from.ref != to.ref)
            val relation = Relation.get(edge.relation)
            require(unique.add(Triple(from.ref, to.ref, relation.id))) { "Такий зв’язок уже існує" }
            if (relation.symmetric) unique.add(Triple(to.ref, from.ref, relation.id))
            used.add(edge.source)
            used.add(edge.target)
            if (relation.historical) {
                next.getOrPut(from.ref) { mutableListOf() }.add(to.ref)
                degree.putIfAbsent(from.ref, 0)
                degree[to.ref] = degree.getOrDefault(to.ref, 0) + 1
            }
        }
        require(used == network.quotes.keys)
        val ready = ArrayDeque(degree.filterValues { it == 0 }.keys)
        while (ready.isNotEmpty()) {
            val ref = ready.removeFirst()
            degree.remove(ref)
            for (other in next[ref].orEmpty()) {
                val count = degree.getValue(other) - 1
                degree[other] = count
                if (count == 0) ready.addLast(other)
            }
        }
        require(degree.isEmpty()) { "Відповіді й перегляди утворюють цикл" }
    }
}

internal data class LinkRequest(val from: BlockSnapshot, val to: BlockSnapshot, val relation: Relation)

internal fun Workspace.connect(requests: List<LinkRequest>, replacing: JournalLink? = null): Workspace {
    val pool = journalNetwork.quotes.toMutableMap()
    val keys = pool.entries.associate { it.value to it.key }.toMutableMap()
    fun key(q: BlockSnapshot) = keys.getOrPut(q) { UUID.randomUUID().toString().also { pool[it] = q } }
    val edges = journalNetwork.links.toMutableList()
    if (replacing != null) require(requests.size == 1 && edges.remove(replacing))
    for ((from, to, relation) in requests) {
        edges += JournalLink(replacing?.id ?: UUID.randomUUID().toString(), from.caseId,
            key(from), key(to), relation.id, replacing?.createdAt ?: System.currentTimeMillis())
    }
    val result = copy(journalNetwork = JournalNetwork(pool, edges).retain(edges))
    JournalIndex(result).validate()
    return result
}

internal fun Workspace.unlink(edge: JournalLink): Workspace =
    copy(journalNetwork = journalNetwork.retain(journalNetwork.links - edge))
