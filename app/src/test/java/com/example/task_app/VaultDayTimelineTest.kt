package com.example.task_app

import androidx.compose.ui.unit.dp
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class VaultDayTimelineTest {
    @Test
    fun halfHourIsCenteredBetweenAdjacentHourTicks() {
        val nine = timelineTimePosition(LocalTime.of(9, 0), 26.dp).value
        val halfPastNine = timelineTimePosition(LocalTime.of(9, 30), 26.dp).value
        val ten = timelineTimePosition(LocalTime.of(10, 0), 26.dp).value

        assertEquals(26f, ten - nine, 0.001f)
        assertEquals((nine + ten) / 2, halfPastNine, 0.001f)
    }

    @Test
    fun adjacentMinutesUseTheSameSpacingAcrossAnHourBoundary() {
        val before = timelineTimePosition(LocalTime.of(9, 59), 26.dp).value
        val at = timelineTimePosition(LocalTime.of(10, 0), 26.dp).value
        val after = timelineTimePosition(LocalTime.of(10, 1), 26.dp).value

        assertEquals(26f / 60, at - before, 0.001f)
        assertEquals(at - before, after - at, 0.001f)
    }

    @Test
    fun timePositionsScaleFromTheMidnightTick() {
        val midnight = LocalTime.MIDNIGHT
        val time = LocalTime.of(9, 30)
        val normal = timelineTimePosition(time, 26.dp) - timelineTimePosition(midnight, 26.dp)
        val zoomed = timelineTimePosition(time, 52.dp) - timelineTimePosition(midnight, 52.dp)

        assertEquals(normal.value * 2f, zoomed.value, 0.001f)
    }

    @Test
    fun pinchKeepsTheTimeUnderItsCenter() {
        val offset = timelineZoomScrollOffset(100f, 50f, 13f, 2f, 500f)

        assertEquals(237f, offset, 0.001f)
        assertEquals(100f, timelineZoomScrollOffset(offset, 50f, 13f, 0.5f, 500f), 0.001f)
    }

    @Test
    fun pinchClampsTheScrollOffsetAtBothEnds() {
        assertEquals(0f, timelineZoomScrollOffset(0f, 50f, 13f, 0.5f, 100f), 0.001f)
        assertEquals(100f, timelineZoomScrollOffset(90f, 50f, 13f, 2f, 100f), 0.001f)
    }
}
