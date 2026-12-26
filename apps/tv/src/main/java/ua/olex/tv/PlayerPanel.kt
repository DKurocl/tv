@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package ua.olex.tv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import ua.olex.tv.ui.ChoicePage
import ua.olex.tv.ui.Glyph
import ua.olex.tv.ui.Symbol

internal data class PlayerPanelState(
    val title:String,
    val ready:Boolean,
    val playing:Boolean,
    val seekable:Boolean,
    val remote:Boolean,
    val external:Boolean,
    val loading:Boolean,
    val nextUp:Int,
    val status:String?,
    val hasChapters:Boolean,
    val speed:Float,
    val episode:String="",
    val sleep:String?=null,
    val ended:Boolean=false,
)

@Composable internal fun sleepLabel(timer:SleepTimer):String?=when(timer.option){
    SleepOption.Off->null
    SleepOption.End->"End of video"
    else->android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(timer.stopAt))
}

@Composable internal fun SleepPage(timer:SleepTimer,close:()->Unit) {
    ChoicePage("Sleep timer",SleepOption.entries.map { it.label },timer.option.ordinal,close,
        footer="Pause at the selected time or stop before the next episode. This applies only to this session.",
        closeOnPick=true){timer.set(SleepOption.entries[it])}
}

@Composable internal fun PlayerPanel(
    state:PlayerPanelState,
    back:()->Unit,
    dismiss:()->Unit,
    toggle:()->Unit,
    seek:(Long)->Unit,
    openPage:(String)->Unit,
    pip:()->Unit,
    cast:()->Unit,
    cancelNext:()->Unit,
    playNext:()->Unit={},
    timeline:@Composable ColumnScope.()->Unit,
){
    val colors=MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)){
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.weight(1f)){
              Surface(shape=MaterialTheme.shapes.extraLarge,color=colors.surfaceContainer){
                Row(Modifier.padding(4.dp),verticalAlignment=Alignment.CenterVertically) {
                    RoundAction("Back",Glyph.BACK,run=back)
                    if(state.title.isNotBlank())
                        Text(state.title,Modifier.padding(horizontal=12.dp),style=MaterialTheme.typography.titleMedium,
                            maxLines=1,overflow=TextOverflow.Ellipsis)
                }
              }
            }
            if(state.ready && !state.ended && state.nextUp==0){
                if(state.sleep==null)RoundAction("Sleep timer",Glyph.SLEEP){openPage("Sleep timer")}
                else FilledTonalButton(onClick={openPage("Sleep timer")},modifier=Modifier.semantics { contentDescription="Sleep timer" }) {
                    Symbol(Glyph.SLEEP,filled=true)
                    Spacer(Modifier.width(8.dp))
                    Text(state.sleep)
                }
            }
            if(state.ready){
                if(state.remote || state.external)FilledTonalButton(onClick=cast) {
                    Text(if(state.remote)"Playing on TV" else "External display")
                } else RoundAction("Cast",Glyph.CAST,run=cast)
            }
        }
        when{
            state.status!=null->Surface(Modifier.align(Alignment.Center).semantics{liveRegion=LiveRegionMode.Polite},shape=MaterialTheme.shapes.large,color=colors.surfaceContainerHighest){
                Column(Modifier.widthIn(max=340.dp).padding(16.dp)) {
                    Text(state.status,style=MaterialTheme.typography.bodyLarge)
                    TextButton(onClick=dismiss){Text("Dismiss")}
                }
            }
            state.nextUp>0->Surface(Modifier.align(Alignment.Center),shape=MaterialTheme.shapes.large,color=colors.surfaceContainer){
                Row(Modifier.padding(start=20.dp,end=8.dp,top=6.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Text("${state.episode} in ${state.nextUp}s",style=MaterialTheme.typography.titleMedium)
                    TextButton(onClick=cancelNext){Text("Cancel")}
                    FilledTonalButton(onClick=playNext){Text("Play now")}
                }
            }
            state.loading->CircularProgressIndicator(Modifier.align(Alignment.Center).semantics{contentDescription="Loading video"})
            state.ready->Row(Modifier.align(Alignment.Center),horizontalArrangement=Arrangement.spacedBy(24.dp),verticalAlignment=Alignment.CenterVertically){
                RoundAction("Back 10 seconds",Glyph.REPLAY_10,state.seekable){seek(-10000)}
                FilledIconButton(onClick=toggle,modifier=Modifier.size(64.dp).semantics{
                    contentDescription=if(state.playing)"Pause" else "Play"
                }) {
                    Symbol(if(state.playing)Glyph.PAUSE else Glyph.PLAY,size=32.dp,filled=true)
                }
                RoundAction("Forward 10 seconds",Glyph.FORWARD_10,state.seekable){seek(10000)}
            }
        }
        if(state.ready && state.nextUp==0 && state.status==null)Surface(Modifier.align(Alignment.BottomCenter),shape=MaterialTheme.shapes.extraLarge,color=colors.surfaceContainer){
            Column(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=4.dp)){
                timeline()
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
                    listOf("Audio","Subtitles").forEach{label->TextButton(onClick={openPage(label)}){Text(label)}}
                    TextButton(onClick={openPage("Speed")}){Text(if(state.speed==1f) "Speed" else "${state.speed}x")}
                    if(state.hasChapters)TextButton(onClick={openPage("Chapters")}){Text("Chapters")}
                    if(!state.remote && !state.external)TextButton(onClick=pip,enabled=state.playing){Text("Picture in picture")}
                }
            }
        }
    }
}

@Composable internal fun ScrubBar(
    position:Long,duration:Long,seekable:Boolean,onDrag:(Float)->Unit,committed:()->Unit
){
    val slider=remember(duration){SliderState(position.toFloat(),trackRange=0f..duration.toFloat())}
    SideEffect { slider.value=position.toFloat().coerceIn(0f,duration.toFloat()) }
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Slider(state=slider,onValueChange=onDrag,enabled=seekable,onValueChangeFinished=committed,modifier=Modifier.weight(1f))
        Text("${clock(position)} / ${clock(duration)}",style=MaterialTheme.typography.labelMedium.copy(fontFeatureSettings="tnum"))
    }
}

private fun clock(ms:Long):String {
    val seconds=ms.coerceAtLeast(0)/1000
    val hours=seconds/3600
    val mins=(seconds/60%60).toString().padStart(2,'0')
    val secs=(seconds%60).toString().padStart(2,'0')
    return if(hours>0)"$hours:$mins:$secs" else "$mins:$secs"
}
