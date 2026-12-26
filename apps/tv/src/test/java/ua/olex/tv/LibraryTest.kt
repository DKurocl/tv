package ua.olex.tv

import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val root=Source("folder","Storage",null)
    private fun parse(path:String,source:Source=root)=Names.parse(path,source,path)
    @Test fun parsesMoviesWithoutDroppingNumericTitles(){
        assertEquals("2001 A Space Odyssey",parse("2001.A.Space.Odyssey.1968.2160p.mkv").title)
        assertEquals(1968,parse("2001.A.Space.Odyssey.1968.2160p.mkv").year)
        assertEquals("1917",parse("1917 (2019).mkv").title)
        assertNull(parse("1917.mkv").episode)
        assertNull(parse("Some.Title.1920x1080.mp4").episode)
    }
    @Test fun skipsCombinedEpisodesAndKeepsShowsSeparate(){
        val joined=parse("Planet.Earth.S01E01E02.mkv")
        val same=parse("planet earth 01x03.mkv")
        val past=parse("Planet.Earth.S00E20.mkv")
        assertEquals(2,joined.last)
        assertEquals(3,same.episode)
        assertEquals(0,past.season)
        assertEquals(same,next(joined,listOf(parse("Other.S01E03.mkv"),same,past,parse("Planet Earth S02E01.mkv"))))
    }
    @Test fun animeVersionsAndSeasonFolderNumbersRetainIdentity(){
        val anime=parse("Anime/Frieren/[Group] Frieren - 02v2 [1080p].mkv")
        assertEquals(Section.Anime,anime.section)
        assertEquals("Frieren",anime.title)
        assertEquals(2,anime.episode)
        val numbered=parse("TV/Monk/Season 06/03 - episode.mkv")
        assertEquals("Monk",numbered.title)
        assertEquals(6,numbered.season)
    }
    @Test fun resumePositionIsBoundedAndCompletedVideosRestart(){
        assertEquals(4000L,Bookmark(4000,8000,false,0).resume)
        assertEquals(0L,Bookmark(4000,8000,true,0).resume)
        assertEquals(8000L,Bookmark(12000,8000,false,0).resume)
        assertEquals(0L,Bookmark(-1000,8000,false,0).resume)
    }
    @Test fun acceptsOnlySupportedContainerExtensionsForUnknownMime(){
        assertTrue(Names.video("Title.MKV"))
        assertFalse(Names.video("Title.mkv.part"))
    }
    @Test fun saysWhatIsLeftToWatch(){
        assertEquals("30 min left",Bookmark(600_000,2_400_000,false,0).left)
        assertEquals("1 min left",Bookmark(2_399_000,2_400_000,false,0).left)
        assertEquals("1 h 5 min left",Bookmark(0,3_900_000,false,0).left)
        assertEquals("2 h left",Bookmark(0,7_200_000,false,0).left)
        assertEquals("",Bookmark(600_000,0,false,0).left)
    }
    @Test fun oneTargetPerTitleRankedByViewingTime(){
        val a=parse("Show.S01E01.mkv")
        val b=parse("Show.S01E02E03.mkv")
        val c=parse("Show.S01E04.mkv")
        val movie=parse("Movie.mp4")
        val marks=mapOf(a.id to Bookmark(20,100,false,10), b.id to Bookmark(100,100,true,30),
            movie.id to Bookmark(5,100,false,20))
        val library=Library(listOf(movie,c,b,a),marks=marks)
        assertEquals(listOf(c,movie),library.resume)
        assertEquals(listOf(movie,b),library.copy(marks=marks+(b.id to Bookmark(40,100,false,15))).resume)
        assertEquals(listOf(movie),library.copy(marks=marks+(c.id to Bookmark(100,100,true,40))).resume)
    }
    @Test fun nextPrefersSameSourceAndSkipsWatchedAcrossSeasons(){
        val a=parse("Show.S01E01.mkv")
        val b=parse("Show.S01E02.mkv")
        val c=parse("Show.S02E01.mkv")
        val other=c.copy(id="alternative",source="server",path="A")
        assertEquals(c,next(a,listOf(b,other,c),mapOf(b.id to Bookmark(0,0,true,10))))
        assertNull(next(c,listOf(a,b,other)))
    }
    @Test fun filtersKeepTheWholeSeriesWhenOneEpisodeMatches(){
        val a=parse("Show.S01E01.mkv")
        val b=parse("Show.S01E02.mkv")
        val movie=parse("Movie.mp4")
        val done=Bookmark(100,100,true,5)
        val shelf=Library(listOf(a,b,movie),marks=mapOf(a.id to done,movie.id to done),watchlist=setOf(movie.titleId))
        assertEquals(listOf(listOf(a,b)),shelf.browse(ViewFilter.Unfinished,"s01e02"))
        assertEquals(listOf(listOf(movie)),shelf.browse(ViewFilter.Watchlist,null))
        assertTrue(shelf.browse(ViewFilter.Watchlist,"Show").isEmpty())
    }
}
