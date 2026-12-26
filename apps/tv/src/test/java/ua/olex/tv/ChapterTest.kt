package ua.olex.tv

import org.junit.Assert.*
import org.junit.Test

class ChapterTest {
    @Test fun automaticSkipRequiresAnUnambiguousNameAndBoundary(){
        val opening=Marker(12000,-1," OP2 ")
        val story=Marker(102000,130000,"Episode")
        assertEquals(opening.copy(end=story.start),introChapter(listOf(opening,story)))
        assertNull(introChapter(listOf(opening)))
        assertNull(introChapter(listOf(opening.copy(end=120000),story)))
        assertNull(introChapter(listOf(story.copy(name="Opening scene"))))
        assertNull(introChapter(listOf(story.copy(name="End credits"))))
        assertEquals(story.copy(name="Intro"),introChapter(listOf(story.copy(name="Intro"))))
    }
    @Test fun skipLabelsAreOnlyAppliedToMarkedChapters(){
        assertEquals("Skip intro",Marker(0,90000,"Opening 2").skip)
        assertEquals("Skip outro",Marker(1200000,1250000,"End credits").skip)
        assertNull(Marker(0,90000,"Open Road").skip)
        assertNull(Marker(1200000,1250000,"Preview").skip)
    }
}
