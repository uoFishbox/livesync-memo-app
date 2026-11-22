package com.example.task_app

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun VaultCalendarTimelineLayout(
    modifier: Modifier,
    timelineVisible: Boolean,
    enabled: Boolean,
    waitingForSave: Boolean,
    onTimelineVisibilityChange: (Boolean) -> Unit,
    editor: @Composable () -> Unit,
    calendar: @Composable (Modifier) -> Unit,
    timeline: @Composable () -> Unit,
) {
    val anchor = if (timelineVisible) 1f else 0f
    var progress by remember { mutableFloatStateOf(anchor) }
    var editorHeight by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val dragThreshold = with(density) { 48.dp.toPx() }
    val flingThreshold = with(density) { 350.dp.toPx() }

    LaunchedEffect(anchor, dragging, waitingForSave) {
        if (!dragging && !waitingForSave && progress != anchor) {
            animate(progress, anchor, animationSpec = tween(240)) { value, _ -> progress = value }
        }
    }

    fun dragBy(delta: Float): Float {
        if (editorHeight == 0) return 0f
        val previous = progress
        progress = (previous - delta / editorHeight).coerceIn(0f, 1f)
        return (previous - progress) * editorHeight
    }

    val finishDrag by rememberUpdatedState<(Float) -> Unit> { velocity ->
        val distance = if (timelineVisible) 1f - progress else progress
        val speed = if (timelineVisible) velocity else -velocity
        val passedThreshold = distance * editorHeight >= minOf(dragThreshold, editorHeight / 2f)
        if (enabled && distance > 0f && (passedThreshold || speed >= flingThreshold)) {
            onTimelineVisibilityChange(!timelineVisible)
        }
        dragging = false
    }
    val canDrag by rememberUpdatedState(enabled && editorHeight > 0)
    val calendarScroll = remember {
        object : NestedScrollConnection {
            private var draggingFromGrid = false

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!canDrag || source != NestedScrollSource.UserInput || available.y == 0f) {
                    return Offset.Zero
                }
                // Let a clipped grid scroll first, then move the calendar with any remaining drag.
                val moved = dragBy(available.y)
                if (moved != 0f) {
                    draggingFromGrid = true
                    dragging = true
                }
                return Offset(0f, moved)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!draggingFromGrid) return Velocity.Zero
                draggingFromGrid = false
                finishDrag(available.y)
                return Velocity(0f, available.y)
            }
        }
    }
    val timelineGesture = Modifier.nestedScroll(calendarScroll).draggable(
        state = rememberDraggableState { dragBy(it) },
        orientation = Orientation.Vertical,
        enabled = canDrag,
        onDragStarted = { dragging = true },
        onDragStopped = { finishDrag(it) },
    )

    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            Box(Modifier.onSizeChanged { editorHeight = it.height }) { editor() }
            Box(Modifier.padding(top = 12.dp)) { calendar(timelineGesture) }
            Box { timeline() }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val calendarMaxHeight = height - minOf(160.dp.roundToPx(), height / 2)
        val calendarPlaceable = measurables[1].measure(
            Constraints(minWidth = width, maxWidth = width, maxHeight = calendarMaxHeight),
        )
        val panelHeight = height - calendarPlaceable.height
        val panelConstraints = Constraints.fixed(width, panelHeight)
        val editorPlaceable = measurables[0].measure(panelConstraints)
        val timelinePlaceable = measurables[2].measure(panelConstraints)

        layout(width, height) {
            val shift = (progress * panelHeight).roundToInt()
            if (shift < panelHeight) editorPlaceable.placeRelative(0, -shift)
            calendarPlaceable.placeRelative(0, panelHeight - shift)
            if (shift > 0) timelinePlaceable.placeRelative(0, height - shift)
        }
    }
}
