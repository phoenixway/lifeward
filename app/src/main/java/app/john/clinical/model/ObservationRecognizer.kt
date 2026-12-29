package app.john.clinical.model

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal fun recognitionKey(vararg parts: Any?): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (part in parts) {
        val value = part.toString()
        digest.update((value.length.toString() + ":").toByteArray())
        digest.update(value.toByteArray())
    }
    return digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

// For legacy entries, preview stable addresses without writing. Materialize only on confirmation.
internal fun JournalEntry.recognitionEntry(): JournalEntry {
    if (blockIds != null) return this
    val document = recognitionKey(caseId, id, markdown)
    return copy(blockIds = parseJournal(markdown, syntaxVersion).indices.map {
        UUID.nameUUIDFromBytes("$document/$it".toByteArray()).toString()
    })
}

internal data class SuggestedTime(val context: ObservationContext, val explanation: String)
internal data class ObservationCandidate(
    val id: String, val source: BlockSnapshot, val range: IntRange, val alternatives: List<Proposal>,
    val documentRange: IntRange,
    val time: SuggestedTime?, val warnings: List<String>, val series: String?, val document: String, val rules: String,
) {
    val fragment get() = source.content.substring(range)
    val clear get() = alternatives.size == 1 && warnings.isEmpty() && alternatives.first().warning == null
    fun draft(option: Proposal): ObservationDraft = ObservationDraft(
        caseId = source.caseId, roots = listOf(option.parameter.version),
        context = time?.context ?: ObservationContext(null, TimePrecision.UNKNOWN),
        inputs = option.inputs, sources = listOf(source), series = series?.let { recognitionKey(it, option.parameter.version) },
        timeConfirmed = time != null, operation = id,
    )
}

internal data class RecognitionResult(val blocks: Int, val candidates: List<ObservationCandidate>, val skipped: Int)

private val clock = Regex("""(?<![\d:])([01]?\d|2[0-3]):([0-5]\d)(?::([0-5]\d))?(?![\d:])""")
private val relative = Regex("""(?<!\d)(\d{1,4}) (хв|хвилин|год|годин) тому(?![\p{L}\p{N}_])""")
private val uncertain = Regex("""(?iu)(?:^|[^\p{L}])(?:не|ні|якщо|чи|хочу|очікую|повторити|ціль\p{L}*|раніше|вчора|завтра|бул[аои]?|буде|стане|через|можливо|план\p{L}*|попередн\p{L}*|версія|номер|if|not|target|yesterday|plan|previous)(?:$|[^\p{L}])|[?№]|[0-9]+[./][0-9]+[./][0-9]+""")
private val protected = Regex("""(?i)https?://|www\.|^\s*>|[«»"\x60]|^\s*(?:~{3,})""")
// Never start an unprefixed rule on the fractional part, range tail or unsigned part.
private fun String.valueStart(i: Int): Boolean {
    val before = getOrNull(i - 1)
    if (before != null && before in "+−-–≈~<>≤≥=") return false
    if (before != null && before in ".,/:" && getOrNull(i - 2)?.isDigit() == true) return false
    return true
}

private val lineBreak = Regex("""\r\n?|\n""")

internal fun documentKey(entry: JournalEntry) =
    recognitionKey(entry.caseId, entry.id, entry.occurredAt, entry.syntaxVersion, entry.markdown)

private fun suggested(text: String, entry: Long, zone: ZoneId): SuggestedTime? {
    val absolute = clock.find(text)
    val ago = relative.find(text)
    val approximate = text.contains("приблизно") || text.contains("близько") ||
        absolute?.let { text.take(it.range.first).trimEnd().lastOrNull() in listOf('~', '≈') } == true
    val precision = if (approximate) TimePrecision.APPROXIMATE else TimePrecision.EXACT
    if (ago != null) {
        val count = ago.groupValues[1].toInt()
        val minutes = if (ago.groupValues[2].startsWith("год")) count * 60 else count
        return SuggestedTime(ObservationContext(entry - minutes * 60_000L, precision), ago.value + " від часу запису")
    }
    if (absolute == null) return null
    val (h, m, s) = absolute.destructured
    val day = Instant.ofEpochMilli(entry).atZone(zone).toLocalDate()
    val local = day.atTime(LocalTime.of(h.toInt(), m.toInt(), s.toIntOrNull() ?: 0))
    // Do not silently move an apparent future time into yesterday or guess a DST offset.
    val offset = zone.rules.getValidOffsets(local).singleOrNull() ?: return null
    val instant = local.toInstant(offset).toEpochMilli()
    return if (instant > entry) null else SuggestedTime(ObservationContext(instant, precision), "Час із тексту, дата запису")
}

internal class ObservationRecognizer(catalog: ParameterCatalog) {
    private val matcher = RuleMatcher(catalog)
    internal val catalogKey = recognitionKey(catalog.latest.values.map { it.version }.sorted(), catalog.archived.sorted())

    fun recognize(original: JournalEntry, only: Set<String>? = null, zone: ZoneId = ZoneId.systemDefault(),
        check: () -> Unit = {}): RecognitionResult {
        val entry = original.recognitionEntry()
        val document = documentKey(entry)
        val rows = mutableListOf<ObservationCandidate>()
        var series: String? = null
        var templates = emptyList<RecognitionPattern>()
        var heading: SuggestedTime? = null
        var previousEnd = 0
        var headingUsed = false
        var inspected = 0
        var skipped = 0
        for (saved in entry.savedBlocks()) {
            check()
            val block = saved.block
            // The parser omits blank lines and multiline terminators from the block list.
            val gap = entry.markdown.substring(previousEnd, block.sourceRange.first)
            previousEnd = block.sourceRange.last + 1
            if (gap.isNotBlank() || lineBreak.findAll(gap).take(2).count() > 1) {
                series = null
                // A time heading may precede its first group by a blank line.
                if (headingUsed || gap.isNotBlank()) heading = null
            }
            val include = only == null || saved.id in only
            if (include) inspected++
            if (block.fenced || block.type.id !in setOf("plain", "observation", JournalSyntax.TEXT_OBSERVATION, "outcome")) {
                series = null
                heading = null
                continue
            }
            if (block.kind != JournalSyntaxKind.PLAIN) series = null
            val source = entry.snapshot(saved)
            var fence: Fence? = null
            var offset = 0
            // Content omits the type header and one backslash per escaped marker.
            // Walk raw and displayed lines together instead of searching for a repeated substring.
            var rawOffset = when (block.kind) {
                JournalSyntaxKind.MULTILINE -> lineBreak.find(block.rawText)?.range?.last?.plus(1) ?: 0
                else -> block.rawText.length - source.content.length
            }
            for (raw in lineBreak.split(source.content)) {
                check()
                val base = offset
                offset += raw.length
                if (source.content.getOrNull(offset) == '\r') offset++
                if (source.content.getOrNull(offset) == '\n') offset++
                if (block.kind == JournalSyntaxKind.MULTILINE && block.rawText.getOrNull(rawOffset) == '\\' &&
                    !block.rawText.startsWith(raw, rawOffset)) rawOffset++
                val absolute = block.sourceRange.first + rawOffset
                rawOffset += offset - base
                val inside = fence
                if (inside != null) {
                    if (inside.closes(raw)) fence = null
                    continue
                }
                fence = Fence.open(raw)
                if (fence != null || raw.length > 8192 || protected.containsMatchIn(raw)) {
                    if (raw.length > 8192 && include) skipped++
                    series = null
                    heading = null
                    continue
                }
                val line = RecognitionLine(raw)
                val text = line.text
                val trimmed = text.trim()
                if (trimmed.isEmpty()) {
                    series = null
                    if (headingUsed) heading = null
                    continue
                }
                if (clock.matches(trimmed)) {
                    heading = suggested(trimmed, entry.occurredAt, zone)
                    headingUsed = false
                    series = null
                    continue
                }
                if (trimmed.endsWith(':')) {
                    val patterns = matcher.series[trimmed.dropLast(1).trimEnd()]
                    if (patterns != null) {
                        series = recognitionKey(document, saved.id, base)
                        templates = patterns
                        continue
                    }
                }
                val start = text.skipSpace(0)
                val hits = mutableListOf<RuleHit>()
                if (series != null) {
                    for (pattern in templates) {
                        val hit = matcher.match(line, start, pattern, true) ?: continue
                        if (text.skipSpace(hit.end) == text.length) hits += hit
                    }
                    if (hits.isEmpty()) series = null
                }
                val times = clock.findAll(text).count() + relative.findAll(text).count()
                val proposed = when (times) {
                    0 -> heading
                    1 -> suggested(text, entry.occurredAt, zone)
                    else -> null
                }
                if (times > 0) heading = null
                if (heading != null) headingUsed = true
                if (!include) continue
                if (hits.isEmpty()) {
                    var attempts = 0
                    for (i in text.indices) {
                        if (text[i] == ' ' || (i > 0 && (text[i - 1].isLetterOrDigit() || text[i - 1] == '_'))) continue
                        val patterns = matcher.prefixes.at(text, i)
                        for (pattern in patterns) matcher.match(line, i, pattern)?.let(hits::add)
                        attempts += patterns.size
                        if (text.valueStart(i)) {
                            for (pattern in matcher.unprefixed) matcher.match(line, i, pattern)?.let(hits::add)
                            attempts += matcher.unprefixed.size
                        }
                        if (attempts > 32768) break
                    }
                    if (attempts > 32768) { skipped++; continue }
                }
                val warnings = buildList {
                    if (uncertain.containsMatchIn(text)) add("Перевірте заперечення, намір або порівняння")
                    if (times > 0 && proposed == null) add("Уточніть дату й час")
                }
                for (group in resolve(hits)) {
                    val begin = line.offset(group.minOf { it.start }) + base
                    val end = line.offset(group.maxOf { it.end }) + base
                    val choices = group.map { it.proposal }
                    val signature = choices.joinToString { it.parameter.version }
                    val key = recognitionKey("local-v1", document, saved.id, begin, end, signature)
                    val location = (absolute + begin - base) until (absolute + end - base)
                    rows += ObservationCandidate(key, source, begin until end, choices, location, proposed, warnings,
                        series, document, catalogKey)
                }
            }
        }
        return RecognitionResult(inspected, rows, skipped)
    }

    // A connected interval is one choice. A complete composite owns its own embedded components.
    private fun resolve(hits: List<RuleHit>): List<List<RuleHit>> {
        val sorted = hits.sortedWith(compareBy<RuleHit> { it.start }.thenByDescending { it.end }
            .thenByDescending { it.proposal.quality == MatchQuality.TEMPLATE })
        val result = mutableListOf<List<RuleHit>>()
        var i = 0
        while (i < sorted.size) {
            val begin = i
            var end = sorted[i++].end
            while (i < sorted.size && sorted[i].start < end) end = maxOf(end, sorted[i++].end)
            val overlaps = sorted.subList(begin, i)
            val full = overlaps.filter { it.proposal.quality != MatchQuality.INCOMPLETE }
            val matches = full.ifEmpty { overlaps }
            val composite = matches.firstOrNull { it.proposal.quality == MatchQuality.TEMPLATE &&
                it.proposal.parameter.parts.isNotEmpty() && it.start == matches.first().start && it.end == end }
            val parts = composite?.proposal?.parameter?.parts?.map { it.version }.orEmpty().toSet()
            result += matches.filterNot {
                it.proposal.parameter.version in parts ||
                    (composite != null && it.proposal.parameter.id == composite.proposal.parameter.id &&
                        it.end < composite.end && it.proposal.inputs.all { (k, v) -> composite.proposal.inputs[k] == v })
            }
                .distinctBy { it.proposal.parameter.id to it.proposal.inputs }
        }
        return result
    }
}
