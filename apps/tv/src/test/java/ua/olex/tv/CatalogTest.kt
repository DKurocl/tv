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
