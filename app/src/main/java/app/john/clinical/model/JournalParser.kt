package app.john.clinical.model

internal enum class JournalSyntaxKind { PLAIN, SINGLE, MULTILINE }

// UTF-16 offsets, inclusive, excluding the final line ending. Gaps belong to the document.
internal data class JournalBlock(
    val type: JournalType,
    val kind: JournalSyntaxKind,
    val sourceRange: IntRange,
    val rawText: String,
    val content: String,
    val fenced: Boolean = false,
)

internal data class Fence(val marker: Char, val width: Int) {
    fun closes(line: String): Boolean {
        val start = line.indent()
        if (start > 3) return false
        var end = start
        while (end < line.length && line[end] == marker) end++
        return end - start >= width && line.substring(end).isBlank()
    }

    companion object {
        fun open(line: String): Fence? {
            val start = line.indent()
            val marker = line.getOrNull(start) ?: return null
            if (start > 3 || (marker != '`' && marker != '~')) return null
            var end = start
            while (end < line.length && line[end] == marker) end++
            if (end - start < 3 || (marker == '`' && line.indexOf(marker, end) >= 0)) return null
            return Fence(marker, end - start)
        }

        private fun String.indent(): Int {
            var start = 0
            while (start < length && this[start] == ' ') start++
            return start
        }
    }
}

internal fun JournalRegistry.marker(line: String, start: Int = 0): JournalType? {
    val colon = line.indexOf(':', start)
    return if (colon > start) this[line.substring(start, colon)] else null
}

private class Multiline(val type: JournalType, val start: Int, var end: Int) {
    val body = StringBuilder()
    var previousEnd: Int? = null

    fun append(source: String, lineStart: Int, lineEnd: Int, escaped: Boolean) {
        previousEnd?.let { body.append(source, it, lineStart) }
        body.append(source, if (escaped) lineStart + 1 else lineStart, lineEnd)
        previousEnd = lineEnd
        end = lineEnd
    }
}

internal data class JournalDocument(val blocks: List<JournalBlock>, val unclosedFence: Boolean)

internal fun parseJournal(source: String, version: Int = JournalSyntax.CURRENT): List<JournalBlock> =
    scanJournal(source, version).blocks

internal fun scanJournal(source: String, version: Int = JournalSyntax.CURRENT): JournalDocument {
    val registry = JournalSyntax.registry(version)
    val blocks = mutableListOf<JournalBlock>()
    var active: Multiline? = null
    var fence: Fence? = null

    fun emit(type: JournalType, kind: JournalSyntaxKind, start: Int, end: Int, content: String, fenced: Boolean = false) {
        blocks += JournalBlock(type, kind, start until end, source.substring(start, end), content, fenced)
    }

    fun finish() {
        val block = active ?: return
        emit(block.type, JournalSyntaxKind.MULTILINE, block.start, block.end, block.body.toString())
        active = null
    }

    var offset = 0
    while (offset < source.length) {
        val start = offset
        while (offset < source.length && source[offset] != '\n' && source[offset] != '\r') offset++
        val end = offset
        if (offset < source.length && source[offset] == '\r') offset++
        if (offset < source.length && source[offset] == '\n') offset++
        val line = source.substring(start, end)
        val inside = fence
        if (inside == null) fence = Fence.open(line)
        else if (inside.closes(line)) fence = null
        val syntax = registry.takeIf { inside == null && fence == null }
        val type = syntax?.marker(line)
        val current = active
        when {
            type != null -> {
                finish()
                val content = line.substringAfter(':').trimStart()
                if (content.isEmpty()) active = Multiline(type, start, end)
                else emit(type, JournalSyntaxKind.SINGLE, start, end, content)
            }
            current != null && syntax != null && line.trim() == "***" -> finish()
            else -> {
                val escaped = line.startsWith('\\') && syntax?.marker(line, 1) != null
                if (current != null) current.append(source, start, end, escaped)
                else if (line.isNotBlank()) {
                    emit(JournalSyntax.plain, JournalSyntaxKind.PLAIN, start, end, if (escaped) line.drop(1) else line, inside != null || fence != null)
                }
            }
        }
    }
    finish()
    return JournalDocument(blocks, fence != null)
}
