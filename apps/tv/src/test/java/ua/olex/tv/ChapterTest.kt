package ua.olex.tv

import org.junit.Assert.*
import org.junit.Test

class ChapterTest {
    @Test fun skipLabelsAreOnlyAppliedToMarkedChapters(){
        assertEquals("Skip intro",Marker(0,90000,"Opening 2").skip)
        assertEquals("Skip outro",Marker(1200000,1250000,"End credits").skip)
        assertNull(Marker(0,90000,"Open Road").skip)
        assertNull(Marker(1200000,1250000,"Preview").skip)
    }
}
