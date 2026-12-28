package app.john.clinical.model

import kotlinx.serialization.Serializable

@Serializable
data class JournalEntry(
    val id: String,
    val caseId: String,
    val occurredAt: Long,
    val title: String,
    val markdown: String,
    val challengeId: String? = null,
    val formerChallengeTitle: String? = null,
    val tags: List<String>? = null,
    val syntaxVersion: Int = JournalSyntax.LEGACY,
    val blockIds: List<String>? = null,
    val reviewEntry: Boolean = false,
    val reviewBlocks: List<String>? = null,
    val reviewMoved: Boolean = false,
    val observationRevision: String? = null,
)

fun Workspace.caseJournal(caseId: String): List<JournalEntry> =
    journalEntries.filter { it.caseId == caseId }.sortedByDescending(JournalEntry::occurredAt)

fun Workspace.challengeJournal(challenge: ClinicalChallenge): List<JournalEntry> =
    caseJournal(challenge.caseId).filter { it.challengeId == challenge.id }

fun Workspace.journalChallengeTitle(entry: JournalEntry): String? =
    challenges.find { it.caseId == entry.caseId && it.id == entry.challengeId }?.title
        ?: entry.formerChallengeTitle

fun Workspace.saveJournalEntry(
    entry: JournalEntry, explicitIds: List<String>? = null, markForReview: Boolean = false,
): Workspace {
    if (entry.markdown.isBlank() || cases.none { it.id == entry.caseId }) return this
    val index = journalEntries.indexOfFirst { it.id == entry.id }
    entry.observationRevision?.let { require(observations.index.revisions[it]?.caseId == entry.caseId) }
    val saved = entry.copy(title = entry.title.trim())
    if (index == -1) {
        if (entry.challengeId != null && challenges.none { it.id == entry.challengeId && it.caseId == entry.caseId }) {
            return this
        }
        return copy(journalEntries = journalEntries + saved.withBlockIds(null).keepReview(markForReview))
    }
    val current = journalEntries[index]
    if (current.caseId != entry.caseId) return this
    val updated = journalEntries.toMutableList().apply {
        val edited = current.copy(
            tags = saved.tags, title = saved.title, markdown = saved.markdown, occurredAt = saved.occurredAt,
            syntaxVersion = saved.syntaxVersion,
        )
        val identified = if (explicitIds == null) edited.withBlockIds(current)
        else edited.copy(blockIds = explicitIds).also { it.savedBlocks() }
        this[index] = identified.keepReview(markForReview)
    }
    val ids = updated[index].blockIds.orEmpty().toSet()
    val lost = if ((ids - current.blockIds.orEmpty().toSet()).isEmpty()) LostBlock.DELETED else LostBlock.AMBIGUOUS
    val book = if (current.blockIds == updated[index].blockIds) observations else observations.remap(current.id) {
        if (it.lost == null && it.ref.blockId !in ids) it.copy(lost = lost) else it
    }
    return copy(observations = book, journalEntries = updated, domain = domain.edited(current, updated[index]),
        journalNetwork = journalNetwork.edited(current, updated[index]))
}

fun Workspace.deleteJournalEntry(caseId: String, id: String, keepQuotes: Boolean = false): Workspace {
    if (journalEntries.none { it.caseId == caseId && it.id == id }) return this
    val removed = journalNetwork.quotes.filterValues { it.ref.entryId == id && it.caseId == caseId }.keys
    val network = if (keepQuotes) journalNetwork.copy(quotes = journalNetwork.quotes.mapValues { (key, quote) ->
        if (key in removed) quote.copy(lost = LostBlock.ENTRY_DELETED) else quote
    }) else journalNetwork
    val remaining = network.links.filterNot { link ->
        val from = network.quotes.getValue(link.source)
        val to = network.quotes.getValue(link.target)
        (!keepQuotes && (link.source in removed || link.target in removed)) ||
            (from.lost == LostBlock.ENTRY_DELETED && to.lost == LostBlock.ENTRY_DELETED)
    }
    val book = observations.remap(id) { if (keepQuotes) it.copy(lost = LostBlock.ENTRY_DELETED) else null }
    return copy(recognitionDecisions = recognitionDecisions.filterValues { it.entryId != id },
        observations = book, domain = domain.removeEntry(id, keepQuotes),
        journalEntries = journalEntries.filterNot { it.id == id }, journalNetwork = network.retain(remaining)).also {
        if (keepQuotes) it.keepDeletedQuotes = id
    }
}

internal val journalTag = Regex("""(?<![\p{L}\p{M}\p{N}_#])#([\p{L}\p{M}\p{N}_-]+)""")

internal fun JournalEntry.allTags() =
    (tags.orEmpty() + journalTag.findAll(markdown).map { it.groupValues[1] })
        .map { it.lowercase() }.distinct()
