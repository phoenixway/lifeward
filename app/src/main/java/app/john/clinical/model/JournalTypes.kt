package app.john.clinical.model

internal enum class JournalAccent { NEUTRAL, PRIMARY, SECONDARY, TERTIARY, ALERT }

internal data class JournalType(
    val id: String,
    val label: String,
    val accent: JournalAccent,
    val aliases: List<String> = emptyList(),
    val quick: Boolean = false,
) {
    val marker get() = aliases.first() + ":"
}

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
    const val CURRENT = 2
    const val TEXT_OBSERVATION = "text_observation"

    val plain = JournalType("plain", "Звичайний текст", JournalAccent.NEUTRAL)

    // Keep accepted spellings independent of display labels. Freeze this list for v1.
    val typesV1 = listOf(
        plain,
        JournalType("observation", "Факт", JournalAccent.PRIMARY,
            listOf("Факт", "Факти", "Спостереження", "Дано", "f", "ф"), quick = true),
        JournalType("interpretation", "Інтерпретація", JournalAccent.SECONDARY, listOf("Інтерпретація", "i", "і"), quick = true),
        JournalType("hypothesis", "Гіпотеза", JournalAccent.SECONDARY, listOf("Гіпотеза", "h", "г")),
        JournalType("question", "Питання", JournalAccent.TERTIARY, listOf("Питання", "q", "п"), quick = true),
        JournalType("decision", "Рішення", JournalAccent.PRIMARY, listOf("Рішення", "d", "р"), quick = true),
        JournalType("intention", "Захід", JournalAccent.TERTIARY, listOf("Захід", "Дія", "todo", "a", "з"), quick = true),
        JournalType("execution", "Виконання", JournalAccent.PRIMARY, listOf("Виконання", "Виконано", "Зроблено", "x", "в"), quick = true),
        JournalType("outcome", "Результат", JournalAccent.PRIMARY, listOf("Результат", "Ефект", "o", "рез"), quick = true),
        JournalType("reflection", "Роздуми", JournalAccent.NEUTRAL, listOf("Роздуми", "Думка", "th", "дум")),
        JournalType("conclusion", "Висновок", JournalAccent.SECONDARY, listOf("Висновок", "c", "вис")),
        JournalType("expectation", "Очікування", JournalAccent.SECONDARY, listOf("Очікування", "e", "оч")),
        JournalType("reminder", "Пам’ятка", JournalAccent.TERTIARY, listOf("Пам'ятка", "m", "м")),
        JournalType("risk", "Ризик", JournalAccent.ALERT, listOf("Ризик", "risk")),
    )
    // Persisted "observation" is Fact. Never reinterpret its old snapshots.
    val typesV2 = buildList {
        for (type in typesV1) {
            if (type.id == "observation") {
                add(type.copy(aliases = type.aliases - "Спостереження"))
                add(JournalType(TEXT_OBSERVATION, "Спостереження", JournalAccent.TERTIARY,
                    listOf("Спостереження", "obs", "сп"), quick = true))
            } else add(type)
        }
    }
    val tools = typesV2.sortedByDescending { it.quick }
    private val oldTools = typesV1.sortedByDescending { it.quick }
    fun toolsFor(version: Int) = when (version) {
        1 -> oldTools
        CURRENT -> tools
        else -> emptyList()
    }
    private val v2 = JournalRegistry(typesV2)
    private val v1 = JournalRegistry(typesV1)

    fun registry(version: Int): JournalRegistry? = when (version) {
        LEGACY -> null
        1 -> v1
        CURRENT -> v2
        else -> throw IllegalArgumentException("Unknown journal syntax $version")
    }
}
