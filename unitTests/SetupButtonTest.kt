package org.smartiscan.email

import org.junit.Assert.*
import org.junit.Test

class SetupButtonTest {
    @Test
    fun threeCharactersFitTheReferenceBounds() {
        val (left, right) = setupButtonPadding(185, 102, 43, 43)
        assertEquals(41, left)
        assertEquals(42, right)
        assertEquals(102, 185 - left - right)
    }

    @Test
    fun sufficientThemePaddingIsUnchanged() {
        assertEquals(41 to 41, setupButtonPadding(185, 102, 41, 41))
        assertEquals(0 to 0, setupButtonPadding(185, 102, 0, 0))
        assertEquals(43 to 43, setupButtonPadding(185, 99, 43, 43))
    }

    @Test
    fun followsDeviceWidthScaling() {
        val (left, right) = setupButtonPadding(206, 113, 48, 48)
        assertEquals(46 to 47, left to right)
        assertTrue(206 - left - right >= 113)
    }

    @Test
    fun preservesAsymmetricThemePaddingProportions() {
        assertEquals(60 to 20, setupButtonPadding(185, 105, 90, 30))
        assertEquals(0 to 83, setupButtonPadding(185, 102, 0, 100))
    }

    @Test
    fun handlesNoRoomWithoutNegativePadding() {
        assertEquals(0 to 0, setupButtonPadding(185, 185, 43, 43))
        assertEquals(0 to 0, setupButtonPadding(185, 190, 43, 43))
        assertEquals(0 to 0, setupButtonPadding(0, 0, 43, 43))
    }

    @Test
    fun avoidsPaddingSumOverflow() {
        assertEquals(41 to 42, setupButtonPadding(185, 102, Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test
    fun rejectsInvalidInputs() {
        for (bad in listOf(-1 to 0, 0 to -1)) {
            assertThrows(IllegalArgumentException::class.java) {
                setupButtonPadding(bad.first, bad.second, 43, 43)
            }
            assertThrows(IllegalArgumentException::class.java) {
                setupButtonPadding(185, 102, bad.first, bad.second)
            }
        }
    }
}
