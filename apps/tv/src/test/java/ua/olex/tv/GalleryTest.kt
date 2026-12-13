package ua.olex.tv

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.tv.ui.AppTheme
import ua.olex.tv.ui.LocalPowerSave
import androidx.compose.runtime.CompositionLocalProvider
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37],qualifiers="w393dp-h873dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryTest {
    @get:Rule val compose=createComposeRule()

    private fun frame(mode:String,name:String) {
        val root=File(requireNotNull(System.getProperty("tv.gallery.dir")),mode).apply{mkdirs()}
        val image=compose.onRoot().captureToImage().asAndroidBitmap()
        require(image.width>0 && image.height>0)
        File(root,"$name.png").outputStream().use{check(image.compress(Bitmap.CompressFormat.PNG,100,it))}
    }

    @Test @Config(qualifiers="+notnight") fun light()=render("light")
    @Test @Config(qualifiers="+night") fun dark()=render("dark")

    private fun render(mode:String) {
        val vm=LibraryModel(RuntimeEnvironment.getApplication())
        vm.state.value=Shelf(busy=false)
        var opened:String?=null
        compose.setContent{
            AppTheme { CompositionLocalProvider(LocalPowerSave provides true){LibraryScreen(vm){opened=it.title}} }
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
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle{vm.state.value=Shelf(busy=true)}
        frame(mode,"21-library-loading")
    }
}
