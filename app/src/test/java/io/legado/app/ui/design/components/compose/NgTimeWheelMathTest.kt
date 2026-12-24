package io.legado.app.ui.design.components.compose

import org.junit.Assert.*
import org.junit.Test

class NgTimeWheelMathTest {
    @Test fun initialCenterRetainsAllValues() {
        for (count in listOf(24, 60)) for (value in 0 until count) {
            val center = NgTimeWheelMath.firstVisible(count, value) + NgTimeWheelMath.HALF_ROWS
            assertEquals(value, NgTimeWheelMath.value(center, count))
            assertFalse(NgTimeWheelMath.needsRecenter(center, count))
        }
    }

    @Test fun wrapsBothHourAndMinuteEdges() {
        for (count in listOf(24, 60)) {
            val zero = NgTimeWheelMath.firstVisible(count, 0) + NgTimeWheelMath.HALF_ROWS
            val end = NgTimeWheelMath.firstVisible(count, count - 1) + NgTimeWheelMath.HALF_ROWS
            assertEquals(count - 1, NgTimeWheelMath.value(zero - 1, count))
            assertEquals(0, NgTimeWheelMath.value(end + 1, count))
        }
    }

    @Test fun recenterRetainsValueAtVirtualEdges() {
        for (count in listOf(24, 60)) {
            for (index in listOf(0, count - 1, NgTimeWheelMath.itemCount(count) - 1)) {
                assertTrue(NgTimeWheelMath.needsRecenter(index, count))
                val value = NgTimeWheelMath.value(index, count)
                val center = NgTimeWheelMath.firstVisible(count, value) + NgTimeWheelMath.HALF_ROWS
                assertEquals(value, NgTimeWheelMath.value(center, count))
                assertFalse(NgTimeWheelMath.needsRecenter(center, count))
            }
        }
    }
}
