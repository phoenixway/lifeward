package app.john.clinical.model

import kotlinx.serialization.Serializable

enum class Horizon(val label: String) { HOUR("Година"), DAY("10 годин"), LATER("Далі") }
enum class Status(val label: String) {
    NEEDS_PLANNING("Потребує планування"),
    PENDING("Очікує виконання"),
    MONITORING("Спостереження"),
    DONE("Виконано"),
}
enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class CaseStatus(val label: String) {
    REVIEW("Потрібно переглянути модель ситуації"),
    PLAN("Потрібно розробити план дій"),
    REVIEWING("Reviewing"),
    EXECUTION("Виконання"),
    MONITORING("Спостереження"),
}

@Serializable
data class ClinicalCase(
    val id: String,
    val patient: String,
    val notes: String,
    val archivedAt: Long? = null,
    val situationModel: String? = null,
    val status: CaseStatus? = null,
    val pauseNote: PauseNote? = null,
    val contextMark: ContextMark? = null,
    val reviewAt: Long? = null,
) {
    val statusLabel: String? get() = if (archivedAt != null) ARCHIVED_LABEL else status?.label

    companion object {
        const val ARCHIVED_LABEL = "Архівовано"
    }
}

@Serializable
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
    val situationModel: String? = null,
    val returnWhen: String? = null,
) {
    fun isDeferred(now: Long) = !immediate && status != Status.DONE &&
        (deferredUntil?.let { it > now } ?: (returnWhen != null))
}

@Serializable
data class ClinicalAction(
    val id: String,
    val challengeId: String,
    val title: String,
    val priorityOrder: Long,
    val done: Boolean = false,
    val note: String = "",
    val cancelledAt: Long? = null,
)
