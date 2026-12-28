package app.john.clinical.model

import kotlinx.serialization.Serializable
import java.math.BigDecimal

enum class ValueStatus(val label: String) {
    VALUE("Значення"), UNKNOWN("Невідомо"), FAILED("Оцінити не вдалося"), CONFLICT("Суперечливі дані"),
    INAPPLICABLE("Не застосовується"), ABSENT("Ознак немає"), OCCURRED("Подія відбулася")
}

enum class ModifierKind(val label: String, val prefix: String) {
    EXACT("Точно", ""), APPROX("Приблизно", "~"), RANGE("Діапазон", ""),
    LESS("Менше", "<"), MORE("Більше", ">"), AT_MOST("Не більше", "≤"), AT_LEAST("Не менше", "≥")
}

// Keep the input lexemes, including decimal separator, sign and trailing zeros.
@Serializable
data class NumericValue(val lower: String, val modifier: ModifierKind, val upper: String? = null) {
    fun display() = modifier.prefix + lower + (upper?.let { "–$it" } ?: "")

    companion object {
        private const val NUMBER = """[+\-−]?(?:\d+(?:[.,]\d+)?|[.,]\d+)"""
        private val pattern = Regex("""\s*(<=|>=|[~≈<>≤≥])?\s*($NUMBER)(?:\s*[–—-]\s*($NUMBER))?\s*""")
        fun parse(text: String, kind: ValueKind, selected: ModifierKind = ModifierKind.EXACT): NumericValue {
            val match = requireNotNull(pattern.matchEntire(text)) { "Перевірте число або межі" }
            val (operator, first, last) = match.destructured
            val modifier = when (operator) {
                "~", "≈" -> ModifierKind.APPROX
                "<" -> ModifierKind.LESS
                ">" -> ModifierKind.MORE
                "<=", "≤" -> ModifierKind.AT_MOST
                ">=", "≥" -> ModifierKind.AT_LEAST
                else -> if (last.isEmpty()) selected else ModifierKind.RANGE
            }
            require(selected == ModifierKind.EXACT || selected == modifier) { "Суперечливі модифікатори" }
            require((modifier == ModifierKind.RANGE) == last.isNotEmpty()) { "Потрібні дві межі" }
            fun decimal(raw: String): BigDecimal {
                val number = BigDecimal(raw.replace(',', '.').replace('−', '-'))
                require(kind != ValueKind.INTEGER || number.scale() == 0) { "Потрібне ціле число" }
                require(kind != ValueKind.DURATION || number.signum() >= 0) { "Перевірте тривалість" }
                return number
            }
            val lower = decimal(first)
            require(last.isEmpty() || decimal(last) >= lower) { "Перевірте порядок меж" }
            return NumericValue(first, modifier, last.ifEmpty { null })
        }
    }
}

@Serializable
data class ObservationValue(
    val status: ValueStatus = ValueStatus.VALUE,
    val number: NumericValue? = null,
    val flag: Boolean? = null,
    val optionIds: List<String> = emptyList(),
    val text: String? = null,
) {
    fun display(p: Parameter): String = when {
        status != ValueStatus.VALUE -> status.label
        number != null -> number.display() + if (p.unit.isBlank()) "" else " " + p.unit
        flag != null -> if (flag) p.yes else p.no
        else -> (optionIds.map { id ->
            val option = p.options.single { it.id == id }
            listOf(option.code, option.name).filter { it.isNotBlank() }.joinToString(" · ")
        } + listOfNotNull(text)).joinToString(", ")
    }
}

@Serializable
data class FieldInput(
    val text: String = "",
    val upper: String = "",
    val modifier: ModifierKind = ModifierKind.EXACT,
    val flag: Boolean? = null,
    val options: List<String> = emptyList(),
    val status: ValueStatus = ValueStatus.VALUE,
    val end: Long? = null,
) {
    fun value(p: Parameter): ObservationValue? {
        if (status != ValueStatus.VALUE) {
            require(status != ValueStatus.ABSENT || p.kind == ValueKind.MULTI)
            require(status != ValueStatus.OCCURRED || p.behavior == TemporalBehavior.EVENT)
            return ObservationValue(status)
        }
        if (text.isBlank() && upper.isBlank() && flag == null && options.isEmpty()) return null
        return when (p.kind) {
            ValueKind.INTEGER, ValueKind.DECIMAL, ValueKind.DURATION -> {
                val raw = if (modifier == ModifierKind.RANGE && upper.isNotBlank()) "$text–$upper" else text
                ObservationValue(number = NumericValue.parse(raw, p.kind, modifier))
            }
            ValueKind.BOOLEAN -> ObservationValue(flag = requireNotNull(flag))
            ValueKind.TEXT -> ObservationValue(text = text)
            ValueKind.ENUM, ValueKind.MULTI, ValueKind.ORDINAL -> {
                require(options.distinct().size == options.size && options.all { id -> p.options.any { it.id == id } })
                val other = text.takeIf { it.isNotBlank() }
                require(other == null || p.allowOther)
                require(p.kind == ValueKind.MULTI || options.size + listOfNotNull(other).size == 1)
                ObservationValue(optionIds = options, text = other)
            }
            ValueKind.COMPOSITE -> error("Очікуються компоненти")
        }
    }
}

internal fun ObservationValue.input(end: Long?) = FieldInput(
    text = number?.lower ?: text.orEmpty(), upper = number?.upper.orEmpty(),
    modifier = number?.modifier ?: ModifierKind.EXACT, flag = flag, options = optionIds, status = status, end = end,
)
