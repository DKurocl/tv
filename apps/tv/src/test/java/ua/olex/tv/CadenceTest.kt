package ua.olex.tv

import org.junit.Assert.*
import org.junit.Test

class CadenceTest {
    @Test fun matchesExactAndFractionalVideoCadences() {
        assertTrue(fitsCadence(24f,24f))
        assertTrue(fitsCadence(48f,23.976f))
        assertTrue(fitsCadence(120f,23.976f))
        assertFalse(fitsCadence(60f,24f))
        assertFalse(fitsCadence(48f,50f))
        assertFalse(fitsCadence(48f,0f))
    }
}
