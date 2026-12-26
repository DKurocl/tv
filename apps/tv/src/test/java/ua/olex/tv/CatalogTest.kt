package ua.olex.tv

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
class CatalogTest {
    @Test fun upgradePreservesHistoryAndWatchlistSurvivesRescan() {
        val app=RuntimeEnvironment.getApplication()
        app.deleteDatabase("tv.db")
        val src=Source("test","Shows",Section.Shows)
        val first=Names.parse("one",src,"Show S01E01.mkv")
        val second=Names.parse("two",src,"Show S01E02.mkv")
        Catalog(app).use { db->
            db.save(src)
            db.replace(src,listOf(first))
            db.save(first.id,100,100,true)
            db.writableDatabase.execSQL("DROP TABLE watchlist")
            db.writableDatabase.execSQL("DROP INDEX recent_bookmark")
            db.writableDatabase.execSQL("DROP INDEX item_episode")
            db.writableDatabase.execSQL("ALTER TABLE item DROP COLUMN titleId")
            db.writableDatabase.version=2
        }
        Catalog(app).use { db->
            assertTrue(db.mark(first.id)!!.watched)
            db.save(second)
            assertEquals(second,db.following(first))
            db.setSaved(first.titleId,true)
            db.replace(src,listOf(first,second))
        }
        Catalog(app).use { db->
            assertEquals(second,db.resume())
            assertEquals(setOf(second.titleId),db.all().watchlist)
            db.setSaved(second.titleId,false)
            assertTrue(db.all().watchlist.isEmpty())
            assertTrue(db.mark(first.id)!!.watched)
        }
    }
    @Test fun shortcutAndLibraryAgreeAcrossSeasonsAndSources(){
        val app=RuntimeEnvironment.getApplication()
        app.deleteDatabase("tv.db")
        Catalog(app).use { db ->
            val folder=Source("folder","Videos",null)
            val entries=listOf("Show S01E01E02.mkv","Show S01E03.mkv","Show S02E01.mkv",
                "Show S02E02.mkv","Final S01E01.mkv","Film (2017).mp4")
                .mapIndexed { i,name -> Names.parse("id$i",folder,name) }
            entries.forEach(db::save)
            db.save(entries[2].copy(id="other",source="server",path="A"))
            fun save(i:Int,watched:Boolean){
                db.save(entries[i].id,50,100,watched)
                db.writableDatabase.execSQL("UPDATE bookmark SET updated=? WHERE id=?",arrayOf<Any>(i+1,entries[i].id))
                assertEquals(db.all().resume.firstOrNull(),db.resume())
            }
            save(0,true);save(1,true);save(4,true)
            assertEquals(entries[2],db.resume())
            save(5,false)
            assertEquals(entries[5],db.resume())
            save(5,true)
            assertEquals(entries[2],db.resume())
        }
    }
    @Test fun progressAndLanguagesSurviveReopenAndRefresh() {
        val app=RuntimeEnvironment.getApplication()
        app.deleteDatabase("tv.db")
        val src=Source("test","Shows",Section.Shows)
        val episode=Names.parse("content://files/1",src,"Pluto S01E03.mkv")
        val languages=Languages("ja","en",false)
        Catalog(app).use { db->
            db.save(src)
            db.replace(src,listOf(episode))
            db.save(episode.series,languages)
            db.save(episode.id,24680,120000,false)
        }
        Catalog(app).use { db->
            assertEquals(episode,db.resume())
            assertEquals(languages,db.pref(episode.series))
            assertEquals(24680L,db.mark(episode.id)?.resume)
            db.replace(src,listOf(episode))
            assertEquals(24680L,db.mark(episode.id)?.resume)
            db.save(episode.id,120000,120000,true)
            assertNull(db.resume())
            assertEquals(0L,db.mark(episode.id)?.resume)
            db.replace(src,null)
            assertNull(db.find(episode.id))
            assertEquals(true,db.mark(episode.id)?.watched)
        }
    }
}
