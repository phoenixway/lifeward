package app.john.clinical.model

import java.util.UUID

internal enum class BlockInput { APPLY, NEW, MULTILINE }

internal data class JournalEdit(
    val text: String,
    val start: Int,
    val end: Int,
    // Source index of each resulting block, only for this explicit edit.
    val origins: List<Int?>,
) {
    fun ids(previous: List<String>?): List<String>? = previous?.let { ids ->
        origins.map { order -> order?.let { ids.getOrNull(it) } ?: UUID.randomUUID().toString() }
    }
}

private val newlines = charArrayOf('\r', '\n')
private fun String.lineStart(at: Int) = lastIndexOfAny(newlines, at - 1) + 1
private fun String.lineEnd(at: Int) = indexOfAny(newlines, at).let { if (it < 0) length else it }
private fun String.afterBreak(at: Int) = when {
    startsWith("\r\n", at) -> at + 2
    at < length && this[at] in newlines -> at + 1
    else -> at
}

private data class Patch(val start: Int, val end: Int, val replacement: String) {
    val delta get() = replacement.length - (end - start)
}

// Selection ends are exclusive. A cursor immediately after the last character still belongs to the line.
internal class JournalEditing(private val source: String, private val version: Int = JournalSyntax.CURRENT) {
    private val document = scanJournal(source, version)
    val blocks = document.blocks
    private val eol = source.lineEnd(0).let { source.substring(it, source.afterBreak(it)).ifEmpty { "\n" } }

    fun active(at: Int): Int? {
        val index = blocks.indexOfLast { it.sourceRange.first <= at }
        val block = blocks.getOrNull(index) ?: return null
        val end = block.sourceRange.last + 1
        if (at <= end) return index
        if (block.kind == JournalSyntaxKind.MULTILINE && at == source.length &&
            source.afterBreak(end) == at) return index
        return null
    }

    fun terminator(block: JournalBlock): IntRange? {
        if (block.kind != JournalSyntaxKind.MULTILINE) return null
        val start = source.afterBreak(block.sourceRange.last + 1)
        val end = source.lineEnd(start)
        return if (source.substring(start, end).trim() == "***") start until end else null
    }

    fun apply(type: JournalType, start: Int, end: Int = start, mode: BlockInput = BlockInput.APPLY): JournalEdit? {
        val local = JournalSyntax.toolsFor(version).firstOrNull { it.id == type.id } ?: return null
        if (local != type) return apply(local, start, end, mode)
        if (start !in 0..source.length || end !in 0..source.length) return null
        val first = minOf(start, end)
        val last = maxOf(start, end)
        val current = active(first)
        if (mode != BlockInput.APPLY) return insert(type, first, current, mode)
        if (first == last && current == null) return insert(type, first, null, mode)
        val orders = if (first == last) setOfNotNull(current) else blocks.indices.filterTo(mutableSetOf()) {
            blocks[it].sourceRange.first < last && blocks[it].sourceRange.last >= first
        }
        if (orders.isEmpty()) return null
        val from = blocks[orders.first()].sourceRange.first
        val to = blocks[orders.last()].sourceRange.last + 1
        if (type != JournalSyntax.plain && orders.size > 1 && first == from &&
            (last == to || last == source.afterBreak(to)) && orders.all { blocks[it].kind == JournalSyntaxKind.PLAIN }) {
            val prefix = type.marker + eol
            val value = prefix + source.substring(from, to) + eol + "***"
            val edit = transform(listOf(Patch(from, to, value)), start, end, retired = orders) ?: return null
            val wrapped = parseJournal(edit.text, version).firstOrNull { it.sourceRange.first == from } ?: return null
            if (wrapped.rawText != value.removeSuffix(eol + "***")) return null
            return edit.copy(start = start + prefix.length, end = end + prefix.length)
        }
        return retype(orders, type, start, end)
    }

    private fun insert(type: JournalType, at: Int, current: Int?, mode: BlockInput): JournalEdit? {
        val block = current?.let { blocks[it] }
        if (block?.fenced == true || (document.unclosedFence && at == source.length)) return null
        val lineStart = source.lineStart(at)
        val lineEnd = source.lineEnd(at)
        if (block == null && source.substring(lineStart, lineEnd).isNotBlank()) return null
        val close = block?.let(::terminator)
        val pos = if (block == null) lineStart else (close ?: block.sourceRange).last + 1
        val before = if (block == null) "" else eol
        val plain = type == JournalSyntax.plain
        if (plain && mode == BlockInput.APPLY) return JournalEdit(source, at, at, blocks.indices.toList())
        val prefix = before + when {
            plain -> if (block?.kind == JournalSyntaxKind.MULTILINE && close == null) "***" + eol else ""
            mode == BlockInput.MULTILINE -> type.marker + eol
            else -> type.marker + " "
        }
        val following = source.afterBreak(if (block == null) lineEnd else pos)
        val needsBoundary = following < source.length && blocks.none {
            it.sourceRange.first == following && it.kind != JournalSyntaxKind.PLAIN
        }
        val guard = !plain && (mode == BlockInput.MULTILINE || needsBoundary)
        val value = prefix + if (guard) eol + "***" else ""
        val cursor = pos + prefix.length
        val edit = transform(listOf(Patch(pos, pos, value)), at, at) ?: return null
        if (!plain && parseJournal(edit.text, version).none { it.sourceRange.first == pos + before.length && it.type == type }) return null
        return edit.copy(start = cursor, end = cursor)
    }

    fun retype(orders: Set<Int>, type: JournalType, start: Int, end: Int = start): JournalEdit? {
        val local = JournalSyntax.toolsFor(version).firstOrNull { it.id == type.id } ?: return null
        if (local != type) return retype(orders, local, start, end)
        if (orders.isEmpty() || orders.any { it !in blocks.indices }) return null
        val patches = mutableListOf<Patch>()
        val retired = mutableSetOf<Int>()
        val targets = mutableMapOf<Int, Int>()
        val plain = type == JournalSyntax.plain
        for (i in orders.sorted()) {
            val block = blocks[i]
            if (block.type == type) continue
            if (block.fenced) return null
            val raw = block.rawText
            val from = block.sourceRange.first
            val previous = blocks.getOrNull(i - 1)
            val guard = if (plain && previous?.kind == JournalSyntaxKind.MULTILINE &&
                i - 1 !in orders && terminator(previous) == null) "***" + eol else ""
            targets[i] = guard.length
            when {
                !plain && block.kind == JournalSyntaxKind.PLAIN -> {
                    val escaped = raw.length - block.content.length
                    patches += Patch(from, from + escaped, type.marker + " ")
                }
                !plain -> patches += Patch(from, from + raw.indexOf(':'), type.aliases.first())
                block.kind == JournalSyntaxKind.SINGLE -> {
                    // Strip only the optional separator space. Remaining indentation belongs to Markdown.
                    val colonEnd = raw.indexOf(':') + 1
                    val prefix = colonEnd + if (raw.getOrNull(colonEnd) == ' ') 1 else 0
                    val literal = JournalSyntax.registry(version)!!.marker(raw.substring(prefix)) != null
                    patches += Patch(from, from + prefix, guard + if (literal) "\\" else "")
                }
                else -> {
                    val header = raw.afterBreak(raw.lineEnd(0))
                    patches += Patch(from, from + header, guard)
                    val body = raw.substring(header)
                    val single = parseJournal(body, version).singleOrNull()
                    if (single == null) retired += i else targets[i] = guard.length + single.sourceRange.first
                    terminator(block)?.let { range ->
                        val after = source.afterBreak(range.last + 1)
                        val removeStart = if (after == range.last + 1) block.sourceRange.last + 1 else range.first
                        patches += Patch(removeStart, after, "")
                    }
                }
            }
        }
        return transform(patches, start, end, targets, retired, type)
    }

    // Verify all untouched boundaries against the real parser. Refuse edits that would
    // hide another block (for instance when selecting only part of a code fence).
    private fun transform(
        patches: List<Patch>, start: Int, end: Int,
        targets: Map<Int, Int> = emptyMap(), retired: Set<Int> = emptySet(),
        targetType: JournalType? = null,
    ): JournalEdit? {
        val text = buildString {
            var offset = 0
            for (p in patches) {
                append(source, offset, p.start)
                append(p.replacement)
                offset = p.end
            }
            append(source, offset, source.length)
        }
        fun mapCursor(at: Int): Int {
            var delta = 0
            for (p in patches) {
                if (at < p.start) break
                if (at <= p.end) return p.start + delta + p.replacement.length
                delta += p.delta
            }
            return at + delta
        }
        val next = parseJournal(text, version)
        val byStart = next.indices.associateBy { next[it].sourceRange.first }
        val origins = MutableList<Int?>(next.size) { null }
        var delta = 0
        var patch = 0
        for ((i, old) in blocks.withIndex()) {
            if (i in retired) continue
            while (patch < patches.size && patches[patch].start < old.sourceRange.first) delta += patches[patch++].delta
            val pos = old.sourceRange.first + delta + (targets[i] ?: 0)
            val order = byStart[pos] ?: return null
            val result = next[order]
            if (i in targets) {
                if (result.type != targetType || (old.kind == JournalSyntaxKind.SINGLE && result.fenced)) return null
            } else if (result.rawText != old.rawText || result.type != old.type || result.fenced != old.fenced) {
                return null
            }
            origins[order] = i
        }
        return JournalEdit(text, mapCursor(start), mapCursor(end), origins)
    }
}
