@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package ua.olex.tv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
    val format:String="",
    val look:Look=Look.Original,
    val zoom:Boolean=false,
    val locked:Boolean=false,
)

@Composable internal fun sleepLabel(timer:SleepTimer):String?=when(timer.option){
    SleepOption.Off->null
    SleepOption.End->"End of video"
    else->android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(timer.stopAt))
}

@Composable internal fun SleepPage(timer:SleepTimer,close:()->Unit) {
    PlayerChoices("Sleep timer",SleepOption.entries.map { it.label },timer.option.ordinal,close,
        "The timer ends with this session."){timer.set(SleepOption.entries[it])}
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
    val haptics=LocalHapticFeedback.current
    val compact=LocalDensity.current.fontScale>1.35f
    if(state.locked && state.status==null && state.nextUp==0){
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),contentAlignment=Alignment.CenterEnd){
            FilledTonalButton(onClick={openPage("Unlock")}) {
                Symbol(Glyph.UNLOCK)
                Spacer(Modifier.width(8.dp))
                Text("Unlock")
            }
        }
        return
    }
    val shade=remember{Brush.verticalGradient(0f to Color.Black.copy(alpha=.76f),
        .36f to Color.Transparent,.60f to Color.Transparent,1f to Color.Black.copy(alpha=.86f))}
    Box(Modifier.fillMaxSize().background(shade).safeDrawingPadding().padding(horizontal=20.dp,vertical=12.dp)){
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),
            verticalAlignment=Alignment.CenterVertically){
            RoundAction("Back",Glyph.BACK,run=back)
            Column(Modifier.weight(1f)){
                Text(state.title,style=MaterialTheme.typography.titleLarge,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(state.format.isNotEmpty() && !compact)
                    Text(state.format,style=MaterialTheme.typography.labelMedium,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if(state.ready && state.nextUp==0){
                Surface(shape=CircleShape,color=colors.surfaceContainer){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        if(!state.remote && !state.external){
                            ToolIcon("Lock controls",Glyph.LOCK){openPage("Lock")}
                            ToolIcon(if(state.zoom)"Fit to screen" else "Fill screen",
                                if(state.zoom)Glyph.ZOOM_OUT else Glyph.ZOOM_IN){openPage("Zoom")}
                        }
                        if(!state.ended){
                            if(state.sleep==null)ToolIcon("Sleep timer",Glyph.SLEEP){openPage("Sleep timer")}
                            else FilledTonalButton(onClick={openPage("Sleep timer")},modifier=Modifier.semantics { contentDescription="Sleep timer" }){
                                Symbol(Glyph.SLEEP,filled=true)
                                Spacer(Modifier.width(8.dp))
                                Text(state.sleep)
                            }
                        }
                        if(state.remote || state.external)TextButton(onClick=cast){
                            Text(if(state.remote)"Playing on TV" else "External display")
                        } else ToolIcon("Cast",Glyph.CAST,cast)
                        ToolIcon("Playback info",Glyph.INFO){openPage("Playback info")}
                    }
                }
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
            state.ready->Row(Modifier.align(Alignment.Center).offset(y=(-17).dp),horizontalArrangement=Arrangement.spacedBy(24.dp),verticalAlignment=Alignment.CenterVertically){
                RoundAction("Back 10 seconds",Glyph.REPLAY_10,state.seekable){seek(-10000)}
                FilledIconButton(onClick={haptics.performHapticFeedback(HapticFeedbackType.ContextClick);toggle()},
                    shapes=IconButtonDefaults.shapes(),modifier=Modifier.size(76.dp).semantics{
                    contentDescription=if(state.playing)"Pause" else "Play"
                }) {
                    Symbol(if(state.playing)Glyph.PAUSE else Glyph.PLAY,size=38.dp,filled=true)
                }
                RoundAction("Forward 10 seconds",Glyph.FORWARD_10,state.seekable){seek(10000)}
            }
        }
        if(state.ready && state.nextUp==0 && state.status==null){
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()){
                timeline()
                Surface(shape=RoundedCornerShape(28.dp),color=colors.surfaceContainer,modifier=Modifier.align(Alignment.CenterHorizontally)){
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=6.dp,vertical=3.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        if(!state.remote && !state.external){
                            FilledTonalButton(onClick={openPage("Picture")},modifier=Modifier.heightIn(min=48.dp)){
                                Symbol(Glyph.PALETTE,filled=state.look!=Look.Original)
                                Spacer(Modifier.width(8.dp))
                                Text(if(state.look==Look.Original)"Picture" else state.look.name)
                            }
                        }
                        @Composable fun tool(label:String,glyph:Glyph,text:String=label){
                            TextButton(onClick={openPage(label)}){
                                if(!compact){Symbol(glyph,size=20.dp);Spacer(Modifier.width(6.dp))}
                                Text(text)
                            }
                        }
                        tool("Audio",Glyph.AUDIO)
                        tool("Subtitles",Glyph.SUBTITLES)
                        tool("Speed",Glyph.SPEED,if(state.speed==1f) "Speed" else "${state.speed}x")
                        if(state.hasChapters)tool("Chapters",Glyph.CHAPTERS)
                        if(!state.remote && !state.external)TextButton(onClick=pip,enabled=state.playing){Text("Picture in picture")}
                    }
                }
            }
        }
    }
}

@Composable private fun ToolIcon(label:String,glyph:Glyph,run:()->Unit){
    IconButton(onClick=run,modifier=Modifier.size(48.dp).semantics{contentDescription=label}){Symbol(glyph)}
}

@Composable internal fun ScrubBar(
    position:Long,duration:Long,seekable:Boolean,onDrag:(Float)->Unit,committed:()->Unit
){
    val slider=remember(duration){SliderState(position.toFloat(),trackRange=0f..duration.toFloat())}
    SideEffect { slider.value=position.toFloat().coerceIn(0f,duration.toFloat()) }
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Text(clock(position),style=MaterialTheme.typography.labelLarge.copy(fontFeatureSettings="tnum"),color=Color.White)
        Slider(state=slider,onValueChange=onDrag,enabled=seekable,onValueChangeFinished=committed,modifier=Modifier.weight(1f).semantics{contentDescription="Video position"})
        Text(clock(duration),style=MaterialTheme.typography.labelLarge.copy(fontFeatureSettings="tnum"),color=Color.White)
    }
}

internal fun clock(ms:Long):String {
    val seconds=ms.coerceAtLeast(0)/1000
    val hours=seconds/3600
    val mins=(seconds/60%60).toString().padStart(2,'0')
    val secs=(seconds%60).toString().padStart(2,'0')
    return if(hours>0)"$hours:$mins:$secs" else "$mins:$secs"
}
