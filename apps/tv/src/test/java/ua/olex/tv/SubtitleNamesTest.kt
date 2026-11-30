package ua.olex.tv

import org.junit.Assert.*
import org.junit.Test

class SubtitleNamesTest {
    @Test fun matchingSidecarsHaveMimeLanguageAndForcedFlag() {
        val v="Frieren S01E01.mkv"
        val english=requireNotNull(SubtitleNames.match(v,"content://test/1","Frieren S01E01.en.forced.ass"))
        assertEquals("text/x-ssa",english.mime)
        assertEquals("en",english.language)
        assertTrue(english.forced)
        assertEquals("application/x-subrip",SubtitleNames.match(v,"content://test/2","Frieren S01E01.srt")?.mime)
        assertNull(SubtitleNames.match(v,"content://test/3","Frieren S01E02.ass"))
    }
}
