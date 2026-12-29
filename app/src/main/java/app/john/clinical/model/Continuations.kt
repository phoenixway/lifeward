package app.john.clinical.model

internal data class Continuation(val title: String, val output: JournalType, val relation: Relation)

internal object Continuations {
    fun type(id: String) = JournalSyntax.typesV2.first { it.id == id }
    private fun option(title: String, output: String, relation: Relation = Relation.BASIS) =
        Continuation(title, type(output), relation)

    val reply = option("Відповісти", "plain", Relation.REPLY)
    private val interpret = option("Інтерпретувати", "interpretation", Relation.INTERPRETS)
    private val question = option("Сформулювати питання", "question", Relation.RELATED)
    private val decision = option("Ухвалити рішення", "decision")
    private val hypothesis = option("Висунути гіпотезу", "hypothesis")
    private val conclude = option("Зробити висновок", "conclusion")
    private val expect = option("Визначити очікування", "expectation")
    private val common = listOf(reply, interpret, question, decision)
    private val suggestions = mapOf(
        JournalSyntax.TEXT_OBSERVATION to listOf(interpret, hypothesis, question, option("Запланувати перевірку", "intention"), decision),
        "observation" to listOf(interpret, hypothesis, question, decision),
        "interpretation" to listOf(conclude, hypothesis, decision, question),
        "hypothesis" to listOf(
            option("Додати аргумент", "reflection", Relation.SUPPORTS),
            option("Додати суперечливий факт", "observation", Relation.CONTRADICTS),
            option("Запланувати перевірку", "intention"), conclude),
        "question" to listOf(option("Відповісти на питання", "plain", Relation.ANSWERS),
            decision, option("Запланувати збір інформації", "intention")),
        "decision" to listOf(option("Записати захід у журналі", "intention", Relation.IMPLEMENTS), expect,
            option("Визначити критерій перегляду", "reminder"),
            option("Переглянути рішення", "decision", Relation.REVISES)),
        "intention" to listOf(option("Записати виконання в журналі", "execution", Relation.EXECUTION), expect,
            option("Переглянути захід", "intention", Relation.REVISES)),
        "execution" to listOf(option("Зафіксувати результат", "outcome", Relation.OUTCOME), expect,
            option("Додати спостереження", JournalSyntax.TEXT_OBSERVATION, Relation.RELATED)),
        "outcome" to listOf(interpret, option("Порівняти з очікуванням", "reflection"), conclude, decision),
        "reflection" to listOf(option("Узагальнити", "interpretation"), question, conclude, decision),
    )

    fun recommended(types: List<String>): List<DomainUse> = when (types.distinct().singleOrNull()) {
        "observation", JournalSyntax.TEXT_OBSERVATION -> listOf(DomainUse.OBSERVE, DomainUse.MODEL, DomainUse.LINK_CHALLENGE, DomainUse.RESULT)
        "interpretation" -> listOf(DomainUse.MODEL, DomainUse.STRATEGY)
        "decision" -> listOf(DomainUse.ACTION, DomainUse.STRATEGY)
        "intention" -> listOf(DomainUse.ACTION)
        "execution" -> listOf(DomainUse.EXECUTE)
        "outcome" -> listOf(DomainUse.RESULT, DomainUse.MODEL)
        else -> listOf(DomainUse.MODEL, DomainUse.ACTION, DomainUse.CHALLENGE)
    }

    fun forTypes(types: List<String>): List<Continuation> =
        (types.distinct().singleOrNull()?.let { suggestions[it] } ?: common).plus(reply).distinct()
}

internal data class ReplySource(val snapshot: BlockSnapshot, val relation: String)

internal data class ReplyContext(
    val sources: List<ReplySource>,
    val blockId: String?,
    val output: String,
    val started: Boolean,
) {
    fun retarget(id: String?, type: String): ReplyContext {
        val reset = type != output || (started && id != blockId)
        return copy(blockId = id, output = type, started = true,
            sources = if (reset) sources.map { it.copy(relation = Relation.RELATED.id) } else sources)
    }
}

internal enum class DomainUse(val label: String) {
    OBSERVE("Зареєструвати спостереження"),
    CHALLENGE("Створити виклик"),
    ACTION("Створити захід на дошці"),
    LINK_CHALLENGE("Пов’язати з викликом"),
    LINK_ACTION("Пов’язати із заходом"),
    MODEL("Оновити модель ситуації"),
    STRATEGY("Оновити стратегію"),
    EXECUTE("Зареєструвати виконання заходу"),
    EVIDENCE("Пов’язати з наявним виконанням"),
    RESULT("Пов’язати як результат виконання")
}
