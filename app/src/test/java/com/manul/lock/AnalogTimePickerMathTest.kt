package com.manul.lock

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class AnalogTimePickerMathTest {
    private fun clockPoint(clockDegrees: Double, radius: Float): Offset {
        val angle = (clockDegrees - 90.0) * PI / 180.0
        return Offset(
            x = 100f + cos(angle).toFloat() * radius,
            y = 100f + sin(angle).toFloat() * radius,
        )
    }

    @Test
    fun outerHourRingMapsClockPositionsTo24HourTime() {
        assertEquals(12, selectedHour(clockPoint(0.0, 70f), 200f, 200f))
        assertEquals(3, selectedHour(clockPoint(90.0, 70f), 200f, 200f))
        assertEquals(6, selectedHour(clockPoint(180.0, 70f), 200f, 200f))
        assertEquals(9, selectedHour(clockPoint(270.0, 70f), 200f, 200f))
    }

    @Test
    fun innerHourRingMapsMidnightAndAfternoonHours() {
        assertEquals(0, selectedHour(clockPoint(0.0, 40f), 200f, 200f))
        assertEquals(15, selectedHour(clockPoint(90.0, 40f), 200f, 200f))
        assertEquals(18, selectedHour(clockPoint(180.0, 40f), 200f, 200f))
        assertEquals(21, selectedHour(clockPoint(270.0, 40f), 200f, 200f))
    }

    @Test
    fun minuteDialMapsAllSixtyMinutePositions() {
        assertEquals(0, selectedMinute(clockPoint(0.0, 70f), 200f, 200f))
        assertEquals(15, selectedMinute(clockPoint(90.0, 70f), 200f, 200f))
        assertEquals(30, selectedMinute(clockPoint(180.0, 70f), 200f, 200f))
        assertEquals(45, selectedMinute(clockPoint(270.0, 70f), 200f, 200f))
        assertEquals(1, selectedMinute(clockPoint(6.0, 70f), 200f, 200f))
    }
}
