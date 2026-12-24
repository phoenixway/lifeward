package app.john.clinical.ui.board

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.john.clinical.model.BoardGroups
import app.john.clinical.model.ClinicalChallenge
import app.john.clinical.ui.components.ListDrop
import app.john.clinical.ui.components.ReorderableList

@Composable
internal fun ReorderableChallengeList(
    list: LazyListState,
    groups: BoardGroups,
    reorder: (String, ListDrop) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(String?, ListDrop?) -> Unit,
) {
    val peerGroups = groups.horizons.values + groups.immediate.groupBy(ClinicalChallenge::horizon).values
    val byId = peerGroups.flatten().associateBy(ClinicalChallenge::id)
    val peerIds = peerGroups.flatMap { peers ->
        val ids = peers.map(ClinicalChallenge::id)
        ids.map { it to ids }
    }.toMap()
    ReorderableList(
        list, peerIds,
        canDrag = { id, x, width ->
            val controlsWidth = if (byId[id]?.immediate == true) 96.dp else 48.dp
            x >= 12.dp.toPx() && x < width - (12.dp + controlsWidth).toPx()
        },
        reorder = reorder,
        modifier = modifier,
        overlay = { id, overlayModifier ->
            byId[id]?.let { item -> DraggedChallengePreview(item, overlayModifier.padding(horizontal = 12.dp)) }
        },
        content = content,
    )
}

@Composable
private fun DraggedChallengePreview(item: ClinicalChallenge, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier, shape = MaterialTheme.shapes.small,
        color = if (item.immediate) colors.errorContainer else colors.surface,
        shadowElevation = 6.dp,
    ) {
        Column(
            Modifier.challengeStripe(colors.challengeAccent(item.status, item.immediate)).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(item.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(item.status.label, style = MaterialTheme.typography.bodySmall)
        }
    }
}
