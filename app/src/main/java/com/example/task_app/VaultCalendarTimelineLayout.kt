package com.example.task_app

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class VaultCalendarMode(val anchor: Float) {
    Compact(-1f),
    Month(0f),
    Timeline(1f),
}

@Composable
internal fun VaultCalendarTimelineLayout(
    modifier: Modifier,
    mode: VaultCalendarMode,
    enabled: Boolean,
    waitingForSave: Boolean,
    onModeChange: (VaultCalendarMode) -> Unit,
    editor: @Composable (toolbarSwipeModifier: Modifier) -> Unit,
    calendar: @Composable (compact: Boolean) -> Unit,
    timeline: (@Composable () -> Unit)? = null,
    toolbar: @Composable (Modifier) -> Unit = {},
    // Floats above whichever panel sits at the bottom of the screen.
    floatingAction: (@Composable () -> Unit)? = null,
) {
    val hasTimeline = timeline != null
    val anchor = mode.anchor
    val currentMode by rememberUpdatedState(mode)
    var progress by remember { mutableFloatStateOf(anchor) }
    var layoutHeight by remember { mutableIntStateOf(0) }
    var monthHeight by remember { mutableIntStateOf(0) }
    var compactHeight by remember { mutableIntStateOf(0) }
    fun timelineTravel() = (layoutHeight - monthHeight).coerceAtLeast(1)
    fun compactTravel() = (monthHeight - compactHeight).coerceAtLeast(1)
    fun positionPx(value: Float) = value * if (value < 0f) compactTravel() else timelineTravel()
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
        val previous = positionPx(progress)
        val mode = currentMode
        val minAnchor = if (mode == VaultCalendarMode.Timeline) 0f else -1f
        val maxAnchor = if (hasTimeline && mode != VaultCalendarMode.Compact) 1f else 0f
        val next = (previous - delta).coerceIn(positionPx(minAnchor), positionPx(maxAnchor))
        progress = next / if (next < 0f) compactTravel() else timelineTravel()
        return previous - next
    }

    val finishDrag by rememberUpdatedState<(Float) -> Unit> { velocity ->
        val distance = progress - anchor
        val movedUp = distance > 0f
        val speed = if (movedUp) -velocity else velocity
        val travel = if (minOf(anchor, progress) < 0f) compactTravel() else timelineTravel()
        val passedThreshold = abs(distance) * travel >= minOf(dragThreshold, travel / 2f)
        if (enabled && distance != 0f && (passedThreshold || speed >= flingThreshold)) {
            val nextMode = when (mode) {
                VaultCalendarMode.Compact, VaultCalendarMode.Timeline -> VaultCalendarMode.Month
                VaultCalendarMode.Month -> if (movedUp) VaultCalendarMode.Timeline else VaultCalendarMode.Compact
            }
            onModeChange(nextMode)
        }
        dragging = false
    }
    val canDrag by rememberUpdatedState(enabled && layoutHeight > 0)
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
                val consumedY = if (!hasTimeline && draggingFromGrid) available.y else moved
                return Offset(0f, consumedY)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!draggingFromGrid) return Velocity.Zero
                draggingFromGrid = false
                finishDrag(available.y)
                return Velocity(0f, available.y)
            }
        }
    }
    val swipeGesture = Modifier.draggable(
        state = rememberDraggableState { dragBy(it) },
        orientation = Orientation.Vertical,
        enabled = canDrag,
        onDragStarted = { dragging = true },
        onDragStopped = { finishDrag(it) },
    )

    var layoutCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var editorToolbarCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var calendarCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val editorToolbarBounds = Modifier.onGloballyPositioned { editorToolbarCoordinates = it }
    val calendarGesture = if (hasTimeline) swipeGesture
        else Modifier.onGloballyPositioned { calendarCoordinates = it }

    // Track moving gesture surfaces from the stationary parent.
    val panelGesture = Modifier
        .onGloballyPositioned { layoutCoordinates = it }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!canDrag || currentMode == VaultCalendarMode.Timeline) return@awaitEachGesture
                val layout = layoutCoordinates?.takeIf { it.isAttached } ?: return@awaitEachGesture
                val position = layout.localToRoot(down.position)
                val onToolbar = editorToolbarCoordinates?.takeIf { it.isAttached }
                    ?.boundsInRoot()?.contains(position) == true
                val onCalendar = calendarCoordinates?.takeIf { it.isAttached }
                    ?.boundsInRoot()?.contains(position) == true
                if (!onToolbar && !onCalendar) return@awaitEachGesture

                var overSlop = 0f
                val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, delta ->
                    // In the sheet, leave drags away from the other calendar mode to the parent.
                    val towardOtherMode = if (currentMode == VaultCalendarMode.Compact) delta < 0f else delta > 0f
                    if (canDrag && (hasTimeline || towardOtherMode)) {
                        overSlop = delta
                        change.consume()
                    }
                } ?: return@awaitEachGesture
                val velocity = VelocityTracker()
                velocity.addPosition(down.uptimeMillis, down.position)
                velocity.addPosition(start.uptimeMillis, start.position)
                dragging = true
                try {
                    dragBy(overSlop)
                    val finished = verticalDrag(start.id) { change ->
                        velocity.addPosition(change.uptimeMillis, change.position)
                        if (canDrag) dragBy(change.positionChange().y)
                        change.consume()
                    }
                    if (finished) finishDrag(velocity.calculateVelocity().y)
                } finally {
                    dragging = false
                }
            }
        }

    Column(modifier.then(panelGesture)) {
        Layout(
            modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { layoutHeight = it.height },
            content = {
                Box { editor(editorToolbarBounds) }
                Layout(
                    modifier = Modifier.nestedScroll(calendarScroll).then(calendarGesture).clipToBounds(),
                    content = {
                        Box(Modifier.padding(top = 8.dp)) { calendar(false) }
                        Box(Modifier.padding(top = 8.dp)) { calendar(true) }
                    },
                ) { children, limits ->
                    val month = children[0].measure(limits)
                    val compact = children[1].measure(limits)
                    monthHeight = month.height
                    compactHeight = compact.height
                    val fraction = (-progress).coerceIn(0f, 1f)
                    val height = (month.height + (compact.height - month.height) * fraction).roundToInt()
                    layout(limits.maxWidth, height) {
                        if (fraction < 1f || mode != VaultCalendarMode.Compact) {
                            month.placeRelativeWithLayer(0, 0) { alpha = 1f - fraction }
                        }
                        if (fraction > 0f || mode == VaultCalendarMode.Compact) {
                            compact.placeRelativeWithLayer(0, height - compact.height) { alpha = fraction }
                        }
                    }
                }
                Box { timeline?.invoke() }
                if (floatingAction != null) {
                    Box { floatingAction() }
                }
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
            val timelinePlaceable = if (hasTimeline) measurables[2].measure(panelConstraints) else null
            val floatingPlaceable = if (floatingAction == null) {
                null
            } else {
                measurables[3].measure(Constraints(maxWidth = width, maxHeight = height))
            }

            layout(width, height) {
                val shift = (progress.coerceAtLeast(0f) * panelHeight).roundToInt()
                if (shift < panelHeight) editorPlaceable.placeRelative(0, -shift)
                calendarPlaceable.placeRelative(0, panelHeight - shift)
                if (shift > 0) timelinePlaceable?.placeRelative(0, height - shift)
                floatingPlaceable?.let { placeable ->
                    // Ride along with the drag: above the calendar while the editor is up,
                    // then over the timeline that is revealed at the bottom.
                    val reveal = if (panelHeight > 0) shift.toFloat() / panelHeight else 1f
                    val bottom = panelHeight - shift + (height - panelHeight + shift) * reveal
                    placeable.placeRelative(width - placeable.width, (bottom - placeable.height).roundToInt())
                }
            }
        }
        toolbar(swipeGesture)
    }
}
