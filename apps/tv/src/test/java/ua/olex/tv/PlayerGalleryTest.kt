package ua.olex.tv

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.tv.ui.AppTheme
import ua.olex.tv.ui.ChoicePage
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37],qualifiers="w873dp-h393dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerGalleryTest {
    @get:Rule val compose=createComposeRule()
    @Test @Config(qualifiers="+notnight") fun light()=render("light")
    @Test @Config(qualifiers="+night") fun dark()=render("dark")
    @Test @Config(qualifiers="+night") fun largeDark()=render("dark-200",2f)
    @Test @Config(qualifiers="+notnight") fun largeLight()=render("light-200",2f)

    @Test @Config(qualifiers="+notnight") fun choicesLight()=renderChoices("light")
    @Test @Config(qualifiers="+night") fun choicesDark()=renderChoices("dark")

    private data class ChoiceFixture(
        val file: String,
        val title: String,
        val options: List<String>,
        val selected: Int,
    )

    private fun renderChoices(mode: String) {
        val fixtures = listOf(
            ChoiceFixture("23-audio-tracks", "Audio", listOf("Japanese · ja", "English · en"), 0),
            ChoiceFixture("24-subtitles", "Subtitles", listOf("Off", "English · en", "Japanese · ja"), 1),
            ChoiceFixture("25-speed", "Speed", listOf("0.5 x", "0.75 x", "1.0 x", "1.25 x", "1.5 x", "2.0 x"), 2),
            ChoiceFixture("26-chapters", "Chapters", listOf("Opening", "Part one", "Ending"), 0),
        )
        val page = mutableStateOf(fixtures.first())
        var selected = -1
        compose.setContent {
            AppTheme {
                val fixture = page.value
                ChoicePage(fixture.title, fixture.options, fixture.selected, {}) { selected = it }
            }
        }
        for (fixture in fixtures) {
            compose.runOnIdle { page.value = fixture }
            compose.onNodeWithText(fixture.title).assertIsDisplayed()
            capture(mode, fixture.file)
        }
        compose.onNodeWithText("Part one").performClick()
        compose.runOnIdle { check(selected == 1) }
    }

    private fun capture(mode: String, name: String) {
        val dir = File(requireNotNull(System.getProperty("tv.gallery.dir")), mode).apply { mkdirs() }
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    private fun render(mode:String,scale:Float=1f){
        val normal=PlayerPanelState("Planet Earth · S01 · E01",true,true,true,false,false,false,0,null,true,1f)
        val screen=mutableStateOf(normal)
        var seek=0L
        var selected=""
        var advanced=false
        val timerPage=mutableStateOf(false)
        compose.setContent{
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale)){ AppTheme{
                val scope=rememberCoroutineScope()
                val timer=remember{SleepTimer(scope){}}
                Box(Modifier.fillMaxSize().background(Color.Black)){
                    if(timerPage.value)SleepPage(timer){timerPage.value=false}
                    else PlayerPanel(screen.value.copy(sleep=sleepLabel(timer)),{}, {}, {}, {seek=it},
                        {selected=it;timerPage.value=it=="Sleep timer"}, {}, {}, {},{advanced=true}){
                        ScrubBar(720000L,2069000L,true,{},{})
                    }
                }
            } }
        }
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back 10 seconds").performClick()
        compose.onNodeWithText("Chapters").performScrollTo().performClick()
        compose.runOnIdle { check(seek==-10000L && selected=="Chapters") }
        compose.mainClock.advanceTimeBy(500)
        val states=listOf(
            "13-player" to normal,
            "14-buffering" to normal.copy(loading=true,playing=false),
            "15-unsupported-codec" to normal.copy(status="This video requires an unsupported hardware decoder.",playing=false),
            "16-cast-connecting" to normal.copy(status="Finding Cast devices..."),
            "17-cast-remote" to normal.copy(remote=true),
            "18-external-display" to normal.copy(external=true),
            "19-next-episode" to normal.copy(nextUp=4,playing=false,episode="S01 · E02"),
        )
        for((name,state) in states){
            compose.runOnIdle{screen.value=state}
            if(!state.loading)compose.mainClock.advanceTimeBy(300)
            capture(mode,name)
        }
        compose.onNodeWithText("Play now").performClick()
        compose.runOnIdle{check(advanced);screen.value=normal}
        compose.onNodeWithContentDescription("Sleep timer").performClick()
        capture(mode,"31-sleep-timer")
        compose.onNodeWithText("End of video").performClick()
        compose.onNodeWithText("End of video").assertIsDisplayed()
        capture(mode,"32-stop-at-end")
    }
}
