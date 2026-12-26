package ua.olex.tv

import android.graphics.Bitmap
import android.view.View
import androidx.activity.ComponentActivity
import androidx.core.view.drawToBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.family.FamilyTheme
import ua.olex.family.LocalPowerSave
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37],qualifiers="w393dp-h873dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()

    private fun frame(mode:String,name:String) {
        val root=File(requireNotNull(System.getProperty("tv.gallery.dir")),mode).apply{mkdirs()}
        val image=galleryBitmap(compose)
        File(root,"$name.png").outputStream().use{check(image.compress(Bitmap.CompressFormat.PNG,100,it))}
    }

    @Test @Config(qualifiers="+notnight") fun light()=render("light")
    @Test @Config(qualifiers="+night") fun dark()=render("dark")
    @Test @Config(qualifiers="+notnight") fun largeLight()=watching("light-200")
    @Test @Config(qualifiers="+night") fun largeDark()=watching("dark-200")

    @Test fun foregroundLibraryObservesLatePlaybackCheckpoint(){
        val app=RuntimeEnvironment.getApplication() as TVApp
        val src=Source("test","Shows",Section.Shows)
        val first=Names.parse("first",src,"Show S01E01.mkv")
        val second=Names.parse("second",src,"Show S01E02.mkv")
        app.db.save(src)
        app.db.replace(src,listOf(first,second))
        val vm=LibraryModel(app)
        try {
            compose.setContent{FamilyTheme{CompositionLocalProvider(LocalPowerSave provides true){LibraryScreen(vm){}}}}
            compose.runOnIdle{vm.reload(false)}
            compose.waitUntil(5000){compose.onAllNodesWithText("2 episodes").fetchSemanticsNodes().isNotEmpty()}
            val initial=vm.state.value.library
            app.db.save(first.id,100,100,true)
            compose.waitUntil(5000){compose.onAllNodesWithText("Up next · S01 · E02").fetchSemanticsNodes().isNotEmpty()}
            compose.runOnIdle{check(vm.state.value.library.resume.single()==second)}
            compose.runOnIdle{vm.pauseScanning()}
            app.db.save(second.id,20,100,false)
            compose.runOnIdle{vm.reload(false)}
            compose.waitUntil(5000){compose.onAllNodesWithText("S01 · E02 · 1 min left").fetchSemanticsNodes().isNotEmpty()}
            compose.runOnIdle{
                check(vm.state.value.library.marks[second.id]?.resume==20L)
                check(vm.state.value.library.items===initial.items)
                vm.pauseScanning()
            }
            app.db.save(Names.parse("third",src,"Show S01E03.mkv"))
            compose.runOnIdle{vm.reload(false)}
            compose.waitUntil(5000){compose.onAllNodesWithText("3 episodes · 1 watched").fetchSemanticsNodes().isNotEmpty()}
            compose.runOnIdle{check(vm.state.value.library.items.size==3)}
        } finally {compose.runOnIdle{vm.pauseScanning()}}
    }

    private fun watching(mode:String) {
        val vm=LibraryModel(RuntimeEnvironment.getApplication())
        val src=Source("gallery","Videos",null)
        val entries=listOf("Show S01E01.mkv","Show S01E02.mkv","Moonlight (2016).mkv")
            .mapIndexed{i,name->Names.parse("content://gallery/$i",src,name)}
        val marks=mapOf(entries[0].id to Bookmark(100,100,true,20), entries[2].id to Bookmark(10,100,false,10))
        vm.state.value=Shelf(Library(entries,listOf(src),marks),busy=false,initialized=true)
        var played:Entry?=null
        compose.setContent{
            FamilyTheme{
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,2f),LocalPowerSave provides true){LibraryScreen(vm){played=it}}
            }
        }
        frame(mode,"02-home")
        compose.onNodeWithText("Up next · S01 · E02").performClick()
        compose.runOnIdle { check(played==entries[1]) }
        compose.onNodeWithContentDescription("Add Moonlight to watchlist").performScrollTo().performClick()
        compose.waitUntil(5000){compose.onAllNodesWithContentDescription("Remove Moonlight from watchlist").fetchSemanticsNodes().isNotEmpty()}
        compose.runOnIdle{check(entries[2].id in vm.state.value.library.watchlist)}
        compose.onNodeWithText("Watchlist").performClick()
        compose.onNodeWithText("Moonlight").assertIsDisplayed()
        compose.onNodeWithText("Show").assertDoesNotExist()
        frame(mode,"29-watchlist")
        compose.onNodeWithText("Moonlight").performClick()
        frame(mode,"27-movie-details")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Remove Moonlight from watchlist").performClick()
        compose.waitUntil(5000){compose.onAllNodesWithText("Star a title to watch later").fetchSemanticsNodes().isNotEmpty()}
        compose.runOnIdle{check(vm.state.value.library.watchlist.isEmpty())}
        compose.onNodeWithText("Star a title to watch later").assertIsDisplayed()
        frame(mode,"30-empty-watchlist")
    }

    private fun render(mode:String) {
        val vm=LibraryModel(RuntimeEnvironment.getApplication())
        vm.state.value=Shelf(busy=false)
        var opened:String?=null
        compose.setContent{
            FamilyTheme { CompositionLocalProvider(LocalPowerSave provides true){LibraryScreen(vm){opened=it.title}} }
        }
        compose.onNodeWithText("Add your videos").assertIsDisplayed()
        frame(mode,"01-empty")
        val local=Source("content://gallery/tree/library","Local videos",null)
        val remote=Source("server:gallery","Living room server",Section.Shows)
        val entries=listOf(
            "Moonlight (2016).mp4",
            "Planet Earth S01E01.mkv",
            "Planet Earth S01E02.mkv",
            "Planet Earth S02E01.mkv",
            "Anime/[Demo] Frieren - 02v2.mkv",
        ).mapIndexed{i,name->Names.parse("content://gallery/$i",local,name)}
        val marks=mapOf(entries[1].id to Bookmark(600000,2400000,false,25))
        compose.runOnIdle{vm.state.value=Shelf(Library(entries,listOf(local,remote),marks),false)}
        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        // One library: the movie, the show and the anime side by side, A to Z, no tabs.
        compose.onNodeWithText("All titles").assertIsDisplayed()
        compose.onNode(hasText("Frieren") and hasText("1 episode")).assertIsDisplayed()
        compose.onNode(hasText("Moonlight") and hasText("2016")).assertIsDisplayed()
        compose.onNode(hasText("Planet Earth") and hasText("3 episodes")).assertIsDisplayed()
        compose.onNodeWithText("Movies").assertDoesNotExist()
        frame(mode,"02-home")
        compose.runOnIdle{
            vm.state.value=Shelf(Library(entries,listOf(local,remote),
                mapOf(entries[1].id to Bookmark(2400000,2400000,true,30),entries[0].id to Bookmark(60,120,false,20)),
                setOf(entries[1].titleId)),false)
        }
        compose.onNodeWithText("Up next · S01 · E02").assertIsDisplayed()
        frame(mode,"04-next")
        compose.onNodeWithText("Watchlist").performClick()
        compose.onNodeWithText("Planet Earth").assertIsDisplayed()
        compose.onNodeWithText("Moonlight").assertDoesNotExist()
        frame(mode,"29-watchlist")
        compose.onNodeWithText("Planet Earth").performClick()
        compose.onNodeWithText("Play next").assertIsDisplayed()
        frame(mode,"06-play-next")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("All").performClick()
        compose.runOnIdle{vm.state.value=Shelf(Library(entries,listOf(local,remote),marks),false)}
        compose.onNode(hasText("Moonlight") and hasClickAction()).performClick()
        compose.onNodeWithText("Play movie").assertIsDisplayed()
        frame(mode,"27-movie-details")
        compose.onNodeWithText("Play movie").performClick()
        compose.runOnIdle { check(opened == "Moonlight") }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onAllNodes(hasText("Planet Earth") and hasClickAction()).onLast().performClick()
        compose.onNodeWithText("Season 2").assertIsDisplayed()
        frame(mode,"05-series")
        compose.onAllNodesWithText("Episode 1").onFirst().performSemanticsAction(SemanticsActions.OnLongClick){it()}
        compose.onNodeWithText("Mark watched").assertIsDisplayed()
        frame(mode,"22-watch-status")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onAllNodesWithText("Episode 1").onFirst().performClick()
        compose.runOnIdle{check(opened=="Planet Earth")}
        compose.onNodeWithContentDescription("Back").performClick()
        frame(mode,"03-search-field")
        compose.onNode(hasText("Search library") and hasClickAction()).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Moonlight")
        compose.onNode(hasText("Moonlight") and hasClickAction() and !hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText("Planet Earth").assertDoesNotExist()
        compose.onNodeWithText("Continue watching").assertDoesNotExist()
        frame(mode,"28-library-search")
        compose.onNodeWithContentDescription("Close search").performClick()
        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()
        frame(mode,"07-settings")
        compose.onNodeWithText("Add folder").performClick()
        frame(mode,"08-folder-type")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Add network source").performClick()
        frame(mode,"09-network-source")
        compose.onNodeWithText("Protocol").performClick()
        frame(mode,"10-protocol-choice")
        compose.onNodeWithText("SMB").performClick()
        // A setting's choice only marks it: the page stays until Back (FAMILY-STYLE).
        compose.onNode(hasText("SMB") and isSelected()).assertIsDisplayed()
        frame(mode,"10b-protocol-picked")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("SMB share address").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Posters and descriptions").performClick()
        // Whether a token is stored is read off the main thread; frame the page once it says so.
        compose.waitUntil(5_000){compose.onAllNodesWithText("Not saved").fetchSemanticsNodes().size==ArtworkProvider.entries.size}
        frame(mode,"11-artwork-settings")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle{vm.state.value=vm.state.value.copy(issues=listOf("Living room server: Source unavailable."))}
        frame(mode,"12-offline-source")
        compose.onNodeWithText("Playback").performClick()
        compose.onNodeWithText("Play next episode").assertIsDisplayed()
        frame(mode,"20-playback-settings")
        compose.onNodeWithText("Save power").performClick()
        compose.onNodeWithText("Skip intros").performScrollTo().performClick()
        compose.runOnIdle {
            val settings=PlaybackSettings(compose.activity)
            check(settings.economy && settings.skipIntros)
        }
        frame(mode,"37-power")
        compose.onNodeWithText("Save power").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle{vm.state.value=Shelf(busy=true)}
        frame(mode,"21-library-loading")
    }
}

/** Draw the laid-out content directly. PixelCopy can still see the initial blank window on Robolectric. */
@OptIn(ExperimentalTestApi::class)
internal fun galleryBitmap(rule:AndroidComposeTestRule<*,ComponentActivity>):Bitmap {
    val image=rule.runOnIdle { rule.activity.findViewById<View>(android.R.id.content).drawToBitmap() }
    val background=image.getPixel(0,0)
    check((0 until image.height step 8).any { y ->
        (0 until image.width step 8).any { x -> image.getPixel(x,y)!=background }
    }){"The window has not drawn any content"}
    return image
}
