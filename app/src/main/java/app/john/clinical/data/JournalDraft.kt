package app.john.clinical.data

import app.john.clinical.model.*
import com.google.gson.Gson
import java.util.UUID

internal data class JournalDraft(
    val entry: JournalEntry,
    val iconChanges: Map<String, String?>,
    // Populated only after an explicit transformation on an addressable document.
    val explicitIds: List<String>? = null,
    val reply: ReplyContext? = null,
    val execution: Execution? = null,
    val action: ClinicalAction? = null,
) {
    fun encode(): String = gson.toJson(copy(entry = entry.forEditing()))

    fun idsFor(saved: JournalEntry?): List<String>? {
        if (saved?.blockIds == null || saved.syntaxVersion != entry.syntaxVersion) return null
        return explicitIds ?: entry.withBlockIds(saved).blockIds
    }

    fun apply(edit: JournalEdit, saved: JournalEntry?): JournalDraft {
        val next = entry.copy(markdown = edit.text)
        val ids = edit.ids(if (reply != null) explicitIds else idsFor(saved))
        return if (reply == null) copy(entry = next, explicitIds = ids)
        else reconcileReply(next, requireNotNull(ids))
    }

    fun type(text: String): JournalDraft {
        val next = entry.copy(markdown = text)
        val ids = explicitIds?.let { next.withBlockIds(entry.copy(blockIds = it)).blockIds }
        return if (reply == null) copy(entry = next, explicitIds = ids)
        else reconcileReply(next, requireNotNull(ids))
    }

    private fun reconcileReply(next: JournalEntry, ids: List<String>): JournalDraft {
        val context = requireNotNull(reply)
        val blocks = parseJournal(next.markdown, next.syntaxVersion)
        val order = when {
            context.blockId != null && context.blockId in ids -> ids.indexOf(context.blockId)
            // Pasting after the untouched suggested marker can create several blocks at once.
            !context.started && entry.markdown.isNotEmpty() && next.markdown.startsWith(entry.markdown) &&
                blocks.firstOrNull()?.type?.id == context.output -> 0
            !context.started && blocks.size == 1 -> 0
            context.blockId != null && explicitIds?.singleOrNull() == context.blockId && blocks.size == 1 &&
                (next.markdown.startsWith(entry.markdown) || entry.markdown.startsWith(next.markdown)) -> 0
            else -> -1
        }
        val block = blocks.getOrNull(order)
        val aligned = if (order >= 0 && ids.size == 1 && context.blockId != null && explicitIds?.size == 1)
            listOf(context.blockId) else ids
        val updated = if (block == null) context.copy(blockId = null)
        else context.retarget(aligned[order], block.type.id).copy(started = context.started || block.content.isNotBlank())
        return copy(entry = next, explicitIds = aligned, reply = updated)
    }

    fun selectReplyBlock(order: Int): JournalDraft {
        val block = parseJournal(entry.markdown, entry.syntaxVersion)[order]
        return copy(reply = requireNotNull(reply).retarget(requireNotNull(explicitIds)[order], block.type.id))
    }

    fun replyOrder(): Int? {
        val id = reply?.blockId ?: return null
        return explicitIds?.indexOf(id)?.takeIf { it >= 0 }
    }

    fun canSave(): Boolean {
        if (entry.markdown.isBlank()) return false
        if (reply == null) return true
        val blocks = parseJournal(entry.markdown, entry.syntaxVersion)
        if (reply.sources.isEmpty() && execution == null && action == null) return blocks.any { it.content.isNotBlank() }
        val block = blocks.getOrNull(replyOrder() ?: return false) ?: return false
        return block.content.isNotBlank() && block.type.id == reply.output &&
            (execution == null || block.type.id in setOf("outcome", "observation", JournalSyntax.TEXT_OBSERVATION))
    }

    fun commit(data: Workspace, mark: Boolean): Workspace {
        require(canSave())
        if (reply == null) return data.saveJournalEntry(entry, explicitIds, mark)
        require(data.journalEntries.none { it.id == entry.id })
        val owner = entry.challengeId?.takeIf { id ->
            data.challenges.any { it.id == id && it.caseId == entry.caseId }
        }
        val saved = data.saveJournalEntry(entry.copy(challengeId = owner), markForReview = mark)
        val newEntry = saved.journalEntries.single { it.id == entry.id }
        if (reply.sources.isEmpty() && execution == null && action == null) return saved
        val block = newEntry.savedBlocks()[requireNotNull(replyOrder())]
        val linked = when {
            execution != null -> {
                require(execution in data.domain.executions && execution.caseId == entry.caseId)
                saved.attach(execution.subject, listOf(newEntry.snapshot(block)), Relation.OUTCOME)
            }
            action != null -> {
                require(action in data.actions)
                saved.attach(action.subject(entry.caseId), listOf(newEntry.snapshot(block)))
            }
            else -> saved
        }
        if (reply.sources.isEmpty()) return linked
        val index = JournalIndex(linked)
        return linked.connect(reply.sources.map { source ->
            val quote = source.snapshot
            val target = when (index.state(entry.caseId, quote)) {
                QuoteState.INVALID -> error("Invalid source")
                QuoteState.DELETED -> quote.copy(lost = LostBlock.ENTRY_DELETED)
                QuoteState.MISSING, QuoteState.AMBIGUOUS -> quote.copy(lost = LostBlock.AMBIGUOUS)
                else -> quote
            }
            LinkRequest(newEntry.snapshot(block), target, Relation.get(source.relation))
        })
    }

    // A stale target is never resolved by its old line number in a changed draft.
    fun locate(saved: JournalEntry, orders: Set<Int>): Set<Int>? {
        if (entry.id != saved.id || entry.caseId != saved.caseId || entry.syntaxVersion != saved.syntaxVersion) return null
        if (entry.markdown == saved.markdown && explicitIds == null) {
            val blocks = parseJournal(entry.markdown, entry.syntaxVersion)
            return orders.takeIf { it.all { order -> order in blocks.indices } }
        }
        val index = idsFor(saved)?.withIndex()?.associate { it.value to it.index } ?: return null
        return orders.mapTo(mutableSetOf()) { order ->
            val id = saved.blockIds?.getOrNull(order) ?: return null
            index[id] ?: return null
        }
    }

    companion object {
        fun fromBoard(caseId: String, action: ClinicalAction?, execution: Execution?): JournalDraft {
            require((action == null) != (execution == null))
            val type = if (execution == null) JournalSyntax.plain else Continuations.type("outcome")
            val prefix = if (execution == null) "" else type.marker + " "
            val entry = JournalEntry(UUID.randomUUID().toString(), caseId, System.currentTimeMillis(),
                "", prefix, syntaxVersion = JournalSyntax.CURRENT)
            val ids = entry.withBlockIds(null).blockIds.orEmpty()
            return JournalDraft(entry, emptyMap(), ids, ReplyContext(emptyList(), ids.singleOrNull(), type.id, false),
                execution, action)
        }

        fun continuation(sources: List<BlockSnapshot>, option: Continuation, challengeId: String? = null): JournalDraft {
            val caseId = sources.first().caseId
            require(sources.all { it.caseId == caseId && it.content.isNotBlank() })
            val prefix = if (option.output == JournalSyntax.plain) "" else option.output.marker + " "
            val entry = JournalEntry(UUID.randomUUID().toString(), caseId, System.currentTimeMillis(),
                "", prefix, challengeId, syntaxVersion = JournalSyntax.CURRENT)
            val ids = entry.withBlockIds(null).blockIds.orEmpty()
            val context = ReplyContext(sources.distinctBy { it.ref }.map { ReplySource(it, option.relation.id) },
                ids.singleOrNull(), option.output.id, false)
            return JournalDraft(entry, emptyMap(), ids, context)
        }

        private val gson = Gson()
        fun decode(json: String): JournalDraft = gson.fromJson(json, JournalDraft::class.java)
    }
}

internal fun JournalEntry.forEditing() =
    copy(blockIds = null, reviewEntry = false, reviewBlocks = null, reviewMoved = false)
