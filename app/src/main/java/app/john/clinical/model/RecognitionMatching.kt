package app.john.clinical.model

internal enum class MatchQuality(val label: String) {
    ALIAS("Синонім"), TEMPLATE("Шаблон"), DICTIONARY("Варіант словника"),
    AMBIGUOUS("Неоднозначно"), INCOMPLETE("Уточніть значення"), CONFLICT("Конфлікт")
}

internal data class Proposal(
    val parameter: Parameter, val inputs: Map<String, FieldInput>, val quality: MatchQuality,
    val rule: String, val units: List<String>, val warning: String? = null,
)

internal data class RuleHit(val start: Int, val end: Int, val proposal: Proposal)

private val numericToken = Regex("""(?:<=|>=|[~≈<>≤≥])? ?[+−-]?(?:[0-9]{1,128}(?:[.,][0-9]{1,128})?|[.,][0-9]{1,128})(?: ?[–-] ?[+−-]?[0-9]{1,128}(?:[.,][0-9]{1,128})?)?""")
private val foreignUnit = Regex("""[°%/\p{L}][°%/\p{L}0-9²³]{0,31}""")
internal fun String.skipSpace(i: Int) = if (getOrNull(i) == ' ') i + 1 else i
private fun String.boundary(i: Int) = getOrNull(i)?.let { !it.isLetterOrDigit() && it != '_' } ?: true
private fun String.numericTail(i: Int): Boolean {
    val tail = getOrNull(i) ?: return false
    return tail.isDigit() || tail in "+−–-" || (tail in ".,:/" && getOrNull(i + 1)?.isDigit() == true)
}

internal class RuleMatcher(catalog: ParameterCatalog) {
    val prefixes = PrefixIndex<RecognitionPattern>()
    val unprefixed = mutableListOf<RecognitionPattern>()
    val series = mutableMapOf<String, MutableList<RecognitionPattern>>()
    private val latest = catalog.latest
    private val words = catalog.versions.mapValues { it.value.choiceWords() }
    private val units = catalog.versions.mapValues { it.value.units() }
    private val knownUnits = PrefixIndex<String>()

    init {
        units.values.flatten().distinct().forEach { knownUnits.add(it, it) }
        for (p in catalog.latest.values) {
            if (!catalog.available(p) || p.recognition?.disabled == true) continue
            if (p.parts.isEmpty() && p.kind != ValueKind.TEXT) for (alias in p.names()) {
                prefixes.add(alias, RecognitionPattern(p, alias, listOf(alias, ""), listOf(p), true))
            }
            for (pattern in p.compileRules(catalog.versions)) {
                if (pattern.prefix.isEmpty()) unprefixed.add(pattern) else prefixes.add(pattern.prefix, pattern)
                if (p.parts.isEmpty()) continue
                val header = pattern.prefix.trimEnd(':', ' ')
                val headlines = if (header.isBlank()) p.names() else (p.names() + header).distinct()
                for (name in headlines) series.getOrPut(name) { mutableListOf() }.add(
                    pattern.copy(literals = listOf("") + pattern.literals.drop(1)))
            }
        }
    }

    private fun option(text: String, at: Int, p: Parameter): Map.Entry<String, List<FieldInput>>? =
        words.getValue(p.version).entries.firstOrNull { (key, _) ->
            text.startsWith(key, at) && text.boundary(at + key.length)
        }

    fun match(original: RecognitionLine, start: Int, pattern: RecognitionPattern, inSeries: Boolean = false): RuleHit? {
        val text = original.text
        val root = pattern.root
        var pos = start + pattern.prefix.length
        val inputs = mutableMapOf<String, FieldInput>()
        val unitLabels = mutableListOf<String>()
        var issue: String? = null
        var quality = when {
            !pattern.alias -> MatchQuality.TEMPLATE
            root.kind.choices || root.kind == ValueKind.BOOLEAN -> MatchQuality.DICTIONARY
            else -> MatchQuality.ALIAS
        }
        fun result(): RuleHit {
            if (pattern.slots.any { latest[it.id]?.version != it.version }) {
                quality = MatchQuality.CONFLICT
                issue = "Змінилася версія компонента. Оновіть склад у словнику й повторіть аналіз."
            }
            return RuleHit(start, pos, Proposal(root, inputs.toMap(), quality, pattern.rule, unitLabels, issue))
        }
        fun incomplete(reason: String): RuleHit? {
            if (pattern.prefix.isEmpty() && !inSeries || pos <= start) return null
            quality = MatchQuality.INCOMPLETE
            issue = reason
            return result()
        }
        if (pattern.alias) {
            if (text.getOrNull(pos)?.isLetter() == true || text.getOrNull(pos) == '_') return null
            pos = text.skipSpace(pos)
            if (text.getOrNull(pos) in listOf(':', '=', '–') ||
                (text.getOrNull(pos) == '-' && text.getOrNull(pos + 1) == ' ')) pos++
        } else if (pattern.literals.first().endsWith(' ') && text.getOrNull(pos) != ' ') return null
        pos = text.skipSpace(pos)
        for ((index, p) in pattern.slots.withIndex()) {
            val key = root.version + "/" + p.version
            val literal = pattern.literals[index + 1]
            val last = index == pattern.slots.lastIndex
            when {
                p.kind.numeric -> {
                    val token = numericToken.matchAt(text, pos) ?: return incomplete("Немає числа · " + p.name)
                    pos = token.range.last + 1
                    val number = try { NumericValue.parse(token.value, p.kind) }
                        catch (_: IllegalArgumentException) { return incomplete("Формат числа · " + p.name) }
                    inputs[key] = ObservationValue(number = number).input(null)
                    if (last && literal.isBlank()) {
                        val unitStart = text.skipSpace(pos)
                        val unit = units.getValue(p.version).firstOrNull {
                            text.startsWith(it, unitStart) && text.boundary(unitStart + it.length)
                        }
                        if (unit != null) {
                            pos = unitStart + unit.length
                            unitLabels += "$unit → " + p.unit
                        } else {
                            val other = foreignUnit.matchAt(text, unitStart)?.value
                            if (other != null && prefixes.at(text, unitStart).isEmpty() &&
                                (unitStart == pos || p.unit.isNotBlank() || knownUnits.at(text, unitStart).isNotEmpty())) {
                                quality = MatchQuality.CONFLICT
                                inputs.remove(key)
                                issue = "Введіть значення в одиниці визначення. Перевірте одиницю «$other» · очікується " + p.unit.ifBlank { "без одиниці" }
                                pos = unitStart + other.length
                            }
                            if (p.unit.isNotBlank()) unitLabels += p.unit + " зі словника"
                        }
                        if (text.numericTail(pos) || !text.boundary(pos)) {
                            inputs.remove(key)
                            return incomplete("Перевірте запис числа")
                        }
                    } else if (p.unit.isNotBlank()) {
                        val suffix = normalizedRule(literal)
                        if (suffix.isNotEmpty() && suffix in units.getValue(p.version)) unitLabels += suffix
                        else {
                            if (last && suffix.any { it.isLetter() || it == '°' || it == '%' }) {
                                inputs.remove(key)
                                issue = "Одиниця в шаблоні відрізняється від " + p.unit
                                quality = MatchQuality.CONFLICT
                            }
                            unitLabels += p.unit + " зі словника"
                        }
                    }
                }
                p.kind == ValueKind.TEXT -> {
                    if (pos >= text.length) return incomplete("Введіть текст вручну")
                    inputs[key] = FieldInput(text = original.original.substring(original.offset(pos)))
                    pos = text.length
                }
                else -> {
                    var choice = option(text, pos, p) ?: return incomplete("Невідомий варіант · " + p.name)
                    do {
                        pos += choice.key.length
                        val value = choice.value.singleOrNull() ?: return incomplete("Синонім кількох варіантів")
                        inputs[key] = if (p.kind == ValueKind.MULTI) FieldInput(
                            options = (inputs[key]?.options.orEmpty() + value.options).distinct()) else value
                        if (p.kind != ValueKind.MULTI) break
                        val separator = text.skipSpace(pos)
                        if (text.getOrNull(separator) !in listOf(',', ';', '+')) break
                        val next = text.skipSpace(separator + 1)
                        val following = option(text, next, p)
                        if (following == null) {
                            // A new named measurement can follow a list in the same line.
                            val newField = prefixes.at(text, next).any {
                                val after = text.getOrNull(next + it.prefix.length)
                                after == null || (!after.isLetter() && after != '_')
                            }
                            if (!newField) return incomplete("Уточніть продовження переліку · " + p.name)
                            break
                        }
                        choice = following
                        pos = next
                    } while (true)
                }
            }
            if (literal.isNotEmpty()) {
                if (!text.startsWith(literal, pos)) {
                    if (inSeries && !last) return incomplete("Неповний рядок серії")
                    return null
                }
                pos += literal.length
            }
        }
        if (pos <= start || !text.boundary(pos)) return null
        if (pattern.prefix.isEmpty() && !inSeries && pattern.slots.first().kind.numeric &&
            start > 0 && text[start - 1] == ' ' && text.getOrNull(start - 2) in listOf('~', '≈', '≤', '≥', '<', '>', '–', '-')) {
            quality = MatchQuality.AMBIGUOUS
            issue = "Уточніть модифікатор"
        }
        if (pattern.bare && !inSeries) {
            if (start != text.skipSpace(0) || text.skipSpace(pos) != text.length) return null
            quality = MatchQuality.AMBIGUOUS
            issue = "Шаблон без назви параметра"
        }
        return result()
    }
}
