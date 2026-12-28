package app.john.clinical.model

internal enum class JournalAccent { NEUTRAL, PRIMARY, SECONDARY, TERTIARY, ALERT }

internal data class JournalType(
    val id: String,
    val label: String,
    val accent: JournalAccent,
    val aliases: List<String> = emptyList(),
)

internal class JournalRegistry(types: List<JournalType>) {
    private val aliases = buildMap<String, JournalType> {
        val ids = mutableSetOf<String>()
        for (type in types) {
            require(type.id.isNotBlank() && ids.add(type.id))
            for (alias in type.aliases) {
                require(alias.isNotBlank() && put(normalize(alias), type) == null) {
                    "Duplicate or empty journal alias: $alias"
                }
            }
        }
    }

    operator fun get(alias: String): JournalType? = aliases[normalize(alias)]

    private fun normalize(text: String) = text.lowercase().replace('’', '\'').replace('ʼ', '\'')
}

internal object JournalSyntax {
    const val LEGACY = 0
    const val CURRENT = 1

    val plain = JournalType("plain", "Звичайний текст", JournalAccent.NEUTRAL)

    // Keep accepted spellings independent of display labels. Freeze this list for v1.
    val typesV1 = listOf(
        plain,
        JournalType("observation", "Факт", JournalAccent.PRIMARY,
            listOf("Факт", "Факти", "Спостереження", "Дано", "f", "ф")),
        JournalType("interpretation", "Інтерпретація", JournalAccent.SECONDARY, listOf("Інтерпретація", "i", "і")),
        JournalType("hypothesis", "Гіпотеза", JournalAccent.SECONDARY, listOf("Гіпотеза", "h", "г")),
        JournalType("question", "Питання", JournalAccent.TERTIARY, listOf("Питання", "q", "п")),
        JournalType("decision", "Рішення", JournalAccent.PRIMARY, listOf("Рішення", "d", "р")),
        JournalType("intention", "Захід", JournalAccent.TERTIARY, listOf("Захід", "Дія", "todo", "a", "з")),
        JournalType("execution", "Виконання", JournalAccent.PRIMARY, listOf("Виконання", "Виконано", "Зроблено", "x", "в")),
        JournalType("outcome", "Результат", JournalAccent.PRIMARY, listOf("Результат", "Ефект", "o", "рез")),
        JournalType("reflection", "Роздуми", JournalAccent.NEUTRAL, listOf("Роздуми", "Думка", "th", "дум")),
        JournalType("conclusion", "Висновок", JournalAccent.SECONDARY, listOf("Висновок", "c", "вис")),
        JournalType("expectation", "Очікування", JournalAccent.SECONDARY, listOf("Очікування", "e", "оч")),
        JournalType("reminder", "Пам’ятка", JournalAccent.TERTIARY, listOf("Пам'ятка", "m", "м")),
        JournalType("risk", "Ризик", JournalAccent.ALERT, listOf("Ризик", "risk")),
    )
    private val v1 = JournalRegistry(typesV1)

    fun registry(version: Int): JournalRegistry? = when (version) {
        LEGACY -> null
        1 -> v1
        else -> throw IllegalArgumentException("Unknown journal syntax $version")
    }
}
