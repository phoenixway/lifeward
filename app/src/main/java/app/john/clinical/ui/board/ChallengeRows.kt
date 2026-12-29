package app.john.clinical.ui.board

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.john.clinical.ChangeWorkspace
import app.john.clinical.model.ClinicalAction
import app.john.clinical.model.ClinicalChallenge
import app.john.clinical.model.Status
import app.john.clinical.ui.components.ListDrop
import app.john.clinical.ui.components.formatDate

internal fun LazyListScope.challengeRows(
    rows: List<ClinicalChallenge>,
    firstActions: Map<String, ClinicalAction>,
    now: Long,
    open: (ClinicalChallenge) -> Unit,
    change: ChangeWorkspace,
    includeHorizon: Boolean,
    draggedId: String? = null,
    drop: ListDrop? = null,
) {
    val byHorizon = rows.groupBy(ClinicalChallenge::horizon)
    items(rows, key = { it.id }) { item ->
        val peers = byHorizon.getValue(item.horizon)
        val index = peers.indexOf(item)
        val deferred = item.isDeferred(now)
        val urgent = item.immediate && item.status != Status.DONE
        val colors = MaterialTheme.colorScheme
        val accent = colors.challengeAccent(item.status, urgent)
        val canMove = item.status != Status.DONE && !deferred
        val reorderActions = if (canMove) buildList {
            if (index > 0) add(CustomAccessibilityAction("Перемістити вище") {
                change({ it.moveChallenge(item.id, -1) }, {})
                true
            })
            if (index < peers.lastIndex) add(CustomAccessibilityAction("Перемістити нижче") {
                change({ it.moveChallenge(item.id, 1) }, {})
                true
            })
        } else emptyList()
        Box {
            Surface(
                Modifier.alpha(if (item.id == draggedId) 0.35f else 1f),
                color = if (urgent) colors.errorContainer else colors.surface,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).challengeStripe(accent),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        Modifier.weight(1f).heightIn(min = 48.dp).clickable { open(item) }
                            .semantics { customActions = reorderActions }
                            .padding(start = 12.dp, top = 12.dp, end = 4.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(item.title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge)
                        val firstAction = firstActions[item.id]
                        firstAction?.let { FirstActionPreview(it) }
                        val meta = buildList {
                            add(item.status.label)
                            if (includeHorizon) add(item.horizon.label)
                            if (deferred) item.deferredUntil?.let { add("До ${formatDate(it)}") }
                            item.returnWhen?.let { add("Умова · $it") }
                            if (item.status != Status.DONE) item.reviewAt?.let {
                                add(if (it <= now) "Час перегляду · ${formatDate(it)}" else formatDate(it))
                            }
                        }
                        Text(
                            meta.joinToString(" · "),
                            modifier = Modifier.padding(top = if (firstAction == null) 0.dp else 3.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    when {
                        item.status == Status.DONE -> IconButton(onClick = {
                            change({ it.editChallenge(item.id) { challenge -> challenge.copy(status = Status.PENDING) } }, {})
                        }) { Icon(Icons.Default.Refresh, "Відновити · ${item.title}") }
                        deferred -> IconButton(onClick = {
                            change({ it.editChallenge(item.id) { challenge -> challenge.copy(deferredUntil = null, returnWhen = null) } }, {})
                        }) { Icon(Icons.Default.Refresh, "Повернути зараз · ${item.title}") }
                        else -> {
                            if (urgent) {
                                IconButton(onClick = {
                                    change({ it.editChallenge(item.id) { challenge -> challenge.copy(immediate = false) } }, {})
                                }) {
                                    Icon(Icons.Default.Warning, "Зняти позначку негайної загрози · ${item.title}",
                                        tint = colors.error)
                                }
                            }
                            IconButton(
                                onClick = {
                                    change({ it.editChallenge(item.id) { challenge -> challenge.copy(status = Status.DONE) } }, {})
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "Позначити виконаним · ${item.title}"
                                },
                            ) {
                                Box(Modifier.size(16.dp).border(1.5.dp, colors.onSurfaceVariant, CircleShape))
                            }
                        }
                    }
                }
            }
            if (drop?.targetId == item.id) {
                HorizontalDivider(
                    Modifier.align(if (drop.after) Alignment.BottomCenter else Alignment.TopCenter),
                    thickness = 2.dp, color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.55f))
    }
}

internal fun ColorScheme.challengeAccent(status: Status, urgent: Boolean): Color =
    if (urgent) error else when (status) {
        Status.NEEDS_PLANNING -> secondary
        Status.PENDING -> tertiary
        Status.MONITORING -> primary
        Status.DONE -> outline
    }

internal fun Modifier.challengeStripe(color: Color): Modifier = drawBehind {
    drawRect(color, size = Size(3.dp.toPx(), size.height))
}
