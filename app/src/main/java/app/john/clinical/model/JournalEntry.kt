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
    val saved = entry.copy(title = entry.title.trim())
    if (index == -1) {
        if (entry.challengeId != null && challenges.none { it.id == entry.challengeId && it.caseId == entry.caseId }) {
            return this
        }
        return copy(journalEntries = journalEntries + saved.withBlockIds(null).keepReview(markForReview))
    }
    val current = journalEntries[index]
    if (current.caseId != entry.caseId) return this
    return copy(journalEntries = journalEntries.toMutableList().apply {
        val edited = current.copy(
            tags = saved.tags, title = saved.title, markdown = saved.markdown, occurredAt = saved.occurredAt,
            syntaxVersion = saved.syntaxVersion,
        )
        val identified = if (explicitIds == null) edited.withBlockIds(current)
        else edited.copy(blockIds = explicitIds).also { it.savedBlocks() }
        this[index] = identified.keepReview(markForReview)
    })
}

fun Workspace.deleteJournalEntry(caseId: String, id: String): Workspace =
    copy(journalEntries = journalEntries.filterNot { it.caseId == caseId && it.id == id })

internal val journalTag = Regex("""(?<![\p{L}\p{M}\p{N}_#])#([\p{L}\p{M}\p{N}_-]+)""")

internal fun JournalEntry.allTags() =
    (tags.orEmpty() + journalTag.findAll(markdown).map { it.groupValues[1] })
        .map { it.lowercase() }.distinct()
