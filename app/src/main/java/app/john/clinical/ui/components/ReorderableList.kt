package app.john.clinical.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal data class ListDrop(val targetId: String, val after: Boolean)

private data class DraggedRow(
    val id: String,
    val peers: List<String>,
    val listIndex: Int,
    val height: Int,
    val grabOffset: Float,
    val finger: Float,
) {
    val top get() = finger - grabOffset

    fun drop(layout: LazyListLayoutInfo): ListDrop? {
        val center = top + height / 2f
        val candidates = layout.visibleItemsInfo.filter { it.key != id && it.key in peers }
        val below = candidates.lastOrNull { it.index > listIndex && center >= it.offset + it.size / 2f }
        val above = candidates.firstOrNull { it.index < listIndex && center <= it.offset + it.size / 2f }
        return when {
            below != null -> ListDrop(below.key as String, after = true)
            above != null -> ListDrop(above.key as String, after = false)
            else -> null
        }
    }

    fun scrollStep(layout: LazyListLayoutInfo, edge: Float, maxStep: Float): Float {
        val first = layout.visibleItemsInfo.find { it.key == peers.first() }
        val last = layout.visibleItemsInfo.find { it.key == peers.last() }
        val start = layout.viewportStartOffset
        val end = layout.viewportEndOffset
        return when {
            finger < start + edge && (first == null || first.offset < start) ->
                -maxStep * ((start + edge - finger) / edge).coerceIn(0f, 1f)
            finger > end - edge && (last == null || last.offset + last.size > end) ->
                maxStep * ((finger - end + edge) / edge).coerceIn(0f, 1f)
            else -> 0f
        }
    }
}

@Composable
internal fun ReorderableList(
    list: LazyListState,
    peerIds: Map<String, List<String>>,
    canDrag: Density.(id: String, x: Float, width: Int) -> Boolean,
    reorder: (String, ListDrop) -> Unit,
    modifier: Modifier = Modifier,
    overlay: @Composable (String, Modifier) -> Unit,
    content: @Composable BoxScope.(String?, ListDrop?) -> Unit,
) {
    val peersById by rememberUpdatedState(peerIds)
    val onReorder by rememberUpdatedState(reorder)
    val acceptsDrag by rememberUpdatedState(canDrag)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var dragged by remember(list) { mutableStateOf<DraggedRow?>(null) }
    val drop = dragged?.drop(list.layoutInfo)

    LaunchedEffect(dragged?.id) {
        val edge = with(density) { 56.dp.toPx() }
        val maxStep = with(density) { 18.dp.toPx() }
        while (dragged != null) {
            withFrameNanos { }
            val step = dragged?.scrollStep(list.layoutInfo, edge, maxStep) ?: break
            if (step != 0f) list.scrollBy(step)
        }
    }

    Box(modifier.clipToBounds().pointerInput(list, haptics) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull {
                down.position.y >= it.offset && down.position.y < it.offset + it.size
            } ?: return@awaitEachGesture
            val sourceId = row.key as? String ?: return@awaitEachGesture
            val peers = peersById[sourceId] ?: return@awaitEachGesture
            if (peers.size < 2 || !acceptsDrag(sourceId, down.position.x, size.width)) return@awaitEachGesture
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val currentRow = list.layoutInfo.visibleItemsInfo.find { it.key == sourceId } ?: return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            dragged = DraggedRow(sourceId, peers, currentRow.index, currentRow.size,
                press.position.y - currentRow.offset, press.position.y)
            try {
                while (true) {
                    val pointer = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == press.id } ?: break
                    if (pointer.isConsumed) break
                    val released = pointer.changedToUp()
                    pointer.consume()
                    dragged = dragged?.copy(finger = pointer.position.y)
                    if (released) {
                        dragged?.drop(list.layoutInfo)?.let { onReorder(sourceId, it) }
                        break
                    }
                }
            } finally {
                dragged = null
            }
        }
    }) {
        content(dragged?.id, drop)
        dragged?.let { moving ->
            val height = with(density) { moving.height.toDp() }
            val maxTop = (list.layoutInfo.viewportSize.height - moving.height).coerceAtLeast(0)
            overlay(
                moving.id,
                Modifier.fillMaxWidth()
                    .offset { IntOffset(0, moving.top.roundToInt().coerceIn(0, maxTop)) }
                    .height(height).clearAndSetSemantics {},
            )
        }
    }
}
