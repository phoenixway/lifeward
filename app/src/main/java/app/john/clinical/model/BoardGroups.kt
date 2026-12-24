package app.john.clinical.model

data class BoardGroups(
    val immediate: List<ClinicalChallenge>,
    val horizons: Map<Horizon, List<ClinicalChallenge>>,
    val deferred: List<ClinicalChallenge>,
    val done: List<ClinicalChallenge>,
)

fun Workspace.boardGroups(caseId: String, now: Long, horizon: Horizon? = null): BoardGroups {
    val items = caseChallenges(caseId).filter { horizon == null || it.horizon == horizon }
    val (done, active) = items.partition { it.status == Status.DONE }
    val (immediate, regular) = active.partition(ClinicalChallenge::immediate)
    val (deferred, visible) = regular.partition { it.isDeferred(now) }
    return BoardGroups(immediate, visible.groupBy(ClinicalChallenge::horizon), deferred, done)
}
