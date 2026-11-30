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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
)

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
    timeline:@Composable ColumnScope.()->Unit,
){
    val colors=MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)){
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
            Surface(shape=MaterialTheme.shapes.extraLarge,color=colors.surfaceContainer){
                Row(Modifier.padding(4.dp),verticalAlignment=Alignment.CenterVertically) {
                    RoundAction("Back",Glyph.BACK,run=back)
                    if(state.title.isNotBlank())
                        Text(state.title,Modifier.widthIn(max=350.dp).padding(horizontal=12.dp),style=MaterialTheme.typography.titleLarge,
                            maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            if(state.ready)FilledTonalButton(onClick=cast) {
                Text(when {state.remote->"Playing on TV";state.external->"External display";else->"Cast"})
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
                Row(Modifier.padding(start=16.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Next episode in ${state.nextUp}",style=MaterialTheme.typography.bodyLarge)
                    TextButton(onClick=cancelNext){Text("Cancel")}
                }
            }
            state.loading->CircularProgressIndicator(Modifier.align(Alignment.Center).semantics{contentDescription="Loading video"})
            state.ready->Row(Modifier.align(Alignment.Center),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.CenterVertically){
                FilledTonalButton(onClick={seek(-10000)},enabled=state.seekable,modifier=Modifier.semantics{contentDescription="Back 10 seconds"}){Text("10s back")}
                FilledIconButton(onClick=toggle,modifier=Modifier.size(64.dp).semantics{
                    contentDescription=if(state.playing)"Pause" else "Play"
                }) {
                    if(state.playing) {
                        val ink=LocalContentColor.current
                        Box(Modifier.size(24.dp).drawBehind {
                            val width=5.dp.toPx()
                            val gap=5.dp.toPx()
                            val x=(size.width-(2*width+gap))/2
                            drawRoundRect(ink,Offset(x,1.dp.toPx()),Size(width,size.height-2.dp.toPx()),CornerRadius(2.dp.toPx()))
                            drawRoundRect(ink,Offset(x+width+gap,1.dp.toPx()),Size(width,size.height-2.dp.toPx()),CornerRadius(2.dp.toPx()))
                        })
                    }else Symbol(Glyph.PLAY,size=28.dp,filled=true)
                }
                FilledTonalButton(onClick={seek(10000)},enabled=state.seekable,modifier=Modifier.semantics{contentDescription="Forward 10 seconds"}){Text("10s ahead")}
            }
        }
        if(state.ready)Surface(Modifier.align(Alignment.BottomCenter),shape=MaterialTheme.shapes.extraLarge,color=colors.surfaceContainer){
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
    Slider(state=slider,onValueChange=onDrag,enabled=seekable,onValueChangeFinished=committed)
    Text("${clock(position)} / ${clock(duration)}",Modifier.padding(start=6.dp),style=MaterialTheme.typography.labelMedium)
}

private fun clock(ms:Long):String {
    val seconds=ms.coerceAtLeast(0)/1000
    val hours=seconds/3600
    val mins=(seconds/60%60).toString().padStart(2,'0')
    val secs=(seconds%60).toString().padStart(2,'0')
    return if(hours>0)"$hours:$mins:$secs" else "$mins:$secs"
}
