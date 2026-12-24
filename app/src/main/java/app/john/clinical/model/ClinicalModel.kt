package app.john.clinical.model

enum class Horizon(val label: String) { HOUR("Година"), DAY("День"), LATER("Далі") }
enum class Status(val label: String) {
    NEEDS_PLANNING("Потребує планування"),
    PENDING("Очікує виконання"),
    MONITORING("Спостереження"),
    DONE("Виконано"),
}
enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class ClinicalCase(
    val id: String,
    val patient: String,
    val notes: String,
    val archivedAt: Long? = null,
)

data class ClinicalChallenge(
    val id: String,
    val caseId: String,
    val title: String,
    val horizon: Horizon,
    val priorityOrder: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val status: Status = Status.NEEDS_PLANNING,
    val immediate: Boolean = false,
    val response: String = "",
    val reviewAt: Long? = null,
    val deferredUntil: Long? = null,
) {
    fun isDeferred(now: Long) = !immediate && (deferredUntil ?: Long.MIN_VALUE) > now
}

data class ClinicalAction(
    val id: String,
    val challengeId: String,
    val title: String,
    val priorityOrder: Long,
    val done: Boolean = false,
    val note: String = "",
)
