package app.john.clinical.model

import kotlinx.serialization.Serializable

@Serializable
data class RecognitionRules(
    val aliases: List<String> = emptyList(),
    val units: List<String> = emptyList(),
    val yes: List<String> = emptyList(),
    val no: List<String> = emptyList(),
    val templates: List<String> = emptyList(),
    val disabled: Boolean = false,
)

// One character at a time. Keep the UTF-16 positions even across emoji and collapsed spaces.
internal class RecognitionLine(val original: String) {
    private val offsets = IntArray(original.length + 1)
    val text = buildString {
        for ((i, c) in original.withIndex()) {
            val folded = when {
                c.isWhitespace() -> ' '
                c in "’ʼ‘" -> '\''
                c in "‐‑‒" -> '-'
                c == '—' -> '–'
                c == '∼' -> '~'
                else -> c.lowercaseChar()
            }
            if (folded == ' ' && lastOrNull() == ' ') continue
            offsets[length] = i
            append(folded)
        }
        offsets[length] = original.length
    }
    fun offset(index: Int) = offsets[index]
}

internal fun normalizedRule(value: String) = RecognitionLine(value).text.trim()

internal fun Parameter.names() = (listOf(name, shortName) + recognition?.aliases.orEmpty())
    .map(::normalizedRule).filter { it.isNotBlank() && it.length <= 128 && it.any(Char::isLetter) }.distinct()

internal fun Parameter.units() = (listOf(unit) + recognition?.units.orEmpty())
    .map(::normalizedRule).filter(String::isNotBlank).distinct().sortedByDescending { it.length }

internal data class RecognitionPattern(
    val root: Parameter, val rule: String, val literals: List<String>, val slots: List<Parameter>,
    val alias: Boolean = false,
) {
    val prefix get() = literals.first().trimEnd()
    val bare get() = literals.all { it.isBlank() }
}

private val identifier = Regex("[a-zA-Z_][a-zA-Z_0-9]{0,31}")
private val placeholder = Regex("""\{([^{}]+)\}""")

internal fun Parameter.compileRules(versions: Map<String, Parameter>): List<RecognitionPattern> {
    val config = recognition ?: RecognitionRules()
    val keys = parts.mapNotNull { it.key }
    require(keys.distinct().size == keys.size && keys.all { identifier.matches(it) }) {
        "Ключі мають бути різними. Використовуйте латинські літери, цифри та _"
    }
    for (values in listOf(config.aliases, config.yes, config.no, config.units) + options.map { it.aliases.orEmpty() }) {
        require(values.size <= 64 && values.all { it.isNotBlank() && it.length <= 128 }) { "Перевірте синоніми" }
    }
    require(config.units.isEmpty() || (kind.numeric && unit.isNotBlank())) { "Спершу вкажіть одиницю" }
    require(config.templates.size <= 32) { "Забагато шаблонів" }
    val fields = if (parts.isEmpty()) mapOf("value" to this)
        else parts.mapNotNull { part -> part.key?.let { it to versions.getValue(part.version) } }.toMap()
    return config.templates.map { template ->
        require(template.length in 1..256 && '\n' !in template && '\r' !in template) { "Один шаблон на рядок, до 256 знаків" }
        val pattern = RecognitionLine(template.trim()).text
        val matches = placeholder.findAll(template.trim()).toList()
        val names = matches.map { it.groupValues[1] }
        require(names.isNotEmpty() && names.distinct() == names) { "Потрібні унікальні заповнювачі у фігурних дужках" }
        val slots = names.map { requireNotNull(fields[it]) { "Невідомий ключ {$it}" } }
        require(parts.all { !it.required || it.key in names }) { "Пропущено обов’язковий компонент" }
        val literals = placeholder.split(pattern)
        require(literals.size == slots.size + 1 && literals.none { '{' in it || '}' in it } &&
            literals.drop(1).dropLast(1).all { it.isNotEmpty() }) { "Перевірте дужки та роздільники" }
        require(slots.withIndex().all { (i, p) -> p.kind != ValueKind.TEXT ||
            (i == slots.lastIndex && literals.last().isEmpty() && literals.first().isNotBlank()) }) {
            "Текст потребує префікса й останньої позиції"
        }
        RecognitionPattern(this, template, literals, slots)
    }
}

internal fun Parameter.choiceWords(): Map<String, List<FieldInput>> {
    val pairs = mutableListOf<Pair<String, FieldInput>>()
    fun add(words: List<String>, value: FieldInput) {
        for (word in words) normalizedRule(word).takeIf { it.isNotBlank() }?.let { pairs += it to value }
    }
    if (kind == ValueKind.BOOLEAN) {
        add(listOf(yes) + recognition?.yes.orEmpty(), FieldInput(flag = true))
        add(listOf(no) + recognition?.no.orEmpty(), FieldInput(flag = false))
    }
    for (option in options) add(listOf(option.name, option.code) + option.aliases.orEmpty(),
        FieldInput(options = listOf(option.id)))
    return pairs.distinct().sortedByDescending { it.first.length }.groupBy({ it.first }, { it.second })
}

// Literal prefixes only. User input is never compiled into a regex.
internal class PrefixIndex<T> {
    private class Node<T> {
        val children = mutableMapOf<Char, Node<T>>()
        val values = mutableListOf<T>()
    }
    private val root = Node<T>()
    fun add(prefix: String, value: T) {
        var node = root
        for (c in prefix) node = node.children.getOrPut(c) { Node() }
        node.values.add(value)
    }

    fun at(text: String, start: Int): List<T> {
        var node = root
        var found: MutableList<T>? = null
        for (i in start until text.length) {
            node = node.children[text[i]] ?: break
            if (node.values.isNotEmpty()) {
                val list = found ?: mutableListOf<T>().also { found = it }
                list.addAll(node.values)
            }
        }
        return found.orEmpty()
    }
}
