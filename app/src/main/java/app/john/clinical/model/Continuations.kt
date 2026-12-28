package app.john.clinical.model

internal data class Continuation(val title: String, val output: JournalType, val relation: Relation)

internal object Continuations {
    fun type(id: String) = JournalSyntax.typesV1.first { it.id == id }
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
        "observation" to listOf(interpret, hypothesis, question, decision),
        "interpretation" to listOf(conclude, hypothesis, decision, question),
        "hypothesis" to listOf(
            option("Додати аргумент", "reflection", Relation.SUPPORTS),
            option("Додати суперечливий факт", "observation", Relation.CONTRADICTS),
            option("Запланувати перевірку", "intention"), conclude),
        "question" to listOf(option("Відповісти на питання", "plain", Relation.ANSWERS),
            decision, option("Запланувати збір інформації", "intention")),
        "decision" to listOf(option("Сформулювати захід", "intention", Relation.IMPLEMENTS), expect,
            option("Визначити критерій перегляду", "reminder"),
            option("Переглянути рішення", "decision", Relation.REVISES)),
        "intention" to listOf(option("Зафіксувати виконання", "execution", Relation.EXECUTION), expect,
            option("Переглянути захід", "intention", Relation.REVISES)),
        "execution" to listOf(option("Зафіксувати результат", "outcome", Relation.OUTCOME), expect,
            option("Додати спостереження", "observation", Relation.RELATED)),
        "outcome" to listOf(interpret, option("Порівняти з очікуванням", "reflection"), conclude, decision),
        "reflection" to listOf(option("Узагальнити", "interpretation"), question, conclude, decision),
    )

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
