@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ua.olex.tv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer
import ua.olex.tv.ui.*
import java.util.Locale
import kotlin.math.roundToInt

internal fun Format.streamLabel():String {
    val codec=when(sampleMimeType){
        MimeTypes.VIDEO_H264->"H.264"
        MimeTypes.VIDEO_H265->"HEVC"
        MimeTypes.VIDEO_DOLBY_VISION->"Dolby Vision"
        else->sampleMimeType?.substringAfter('/')?.uppercase(Locale.ROOT)
    }
    return listOfNotNull(if(width>0 && height>0)"$width × $height" else null,codec,
        if(frameRate>0)"${decimal(frameRate)} fps" else null,if(isHdr())"HDR" else null).joinToString("  ·  ")
}
private fun decimal(value:Float)="%.3f".format(Locale.ROOT,value).trimEnd('0').trimEnd('.')

internal fun Format.trackLabel(index:Int):String {
    val name=language?.takeUnless{it=="und"}?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
    val audio=if(channelCount>0)when(channelCount){1->"Mono";2->"Stereo";6->"5.1";8->"7.1";else->"$channelCount channels"} else null
    return listOfNotNull(label?.takeIf(String::isNotBlank),name?.takeIf(String::isNotBlank),audio)
        .distinctBy{it.lowercase(Locale.ROOT)}.joinToString(" · ").ifBlank{"Track ${index+1}"}
}

@Composable internal fun PlayerDrawer(title:String,close:()->Unit,body:@Composable ColumnScope.()->Unit){
    val large=LocalDensity.current.fontScale>1.35f
    Box(Modifier.fillMaxSize()){
        Box(Modifier.matchParentSize().clickable(interactionSource=remember{MutableInteractionSource()},indication=null,onClickLabel="Close",onClick=close))
        Surface(modifier=Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(10.dp)
            .widthIn(max=if(large)460.dp else 356.dp).fillMaxSize(),
            color=MaterialTheme.colorScheme.surfaceContainerLow,shape=RoundedCornerShape(28.dp)){
            Column(Modifier.padding(horizontal=14.dp)){
                AppHeader(title,close)
                body()
            }
        }
    }
}

@Composable internal fun PlayerChoices(title:String,labels:List<String>,active:Int,close:()->Unit,footer:String?=null,select:(Int)->Unit){
    val haptics=rememberHaptics()
    PlayerDrawer(title,close){
        LazyColumn(Modifier.selectableGroup(),contentPadding=PaddingValues(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
            itemsIndexed(labels){i,label->
                FamilyRow(RowPlace(i==0,i==labels.lastIndex),label,null,selected=i==active,
                    leading={RadioButton(selected=i==active,onClick=null)},onClick={
                        haptics.tick()
                        select(i)
                        close()
                    })
            }
            if(footer!=null)item{Text(footer,Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium)}
        }
    }
}

@Composable internal fun PictureDrawer(mode:Picture,limit:String?,close:()->Unit,compare:(Boolean)->Unit,change:(Picture)->Unit){
    val haptics=rememberHaptics()
    val context=LocalContext.current
    val settings=remember(context){PlaybackSettings(context)}
    val amount=mode.strength
    var original by remember(mode.look){mutableStateOf(false)}
    if(original)DisposableEffect(Unit){
        compare(true)
        onDispose{compare(false)}
    }
    PlayerDrawer("Picture",close){
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            if(limit!=null){
                FamilyRow(RowPlace.Alone,"Original",limit,leading={Symbol(Glyph.MOVIE)})
            }else{
                Look.entries.chunked(2).forEach { pair ->
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        pair.forEach{look->
                            val active=look==mode.look
                            val cs=MaterialTheme.colorScheme
                            Surface(selected=active,onClick={
                                if(!active){
                                    haptics.tick()
                                    change(if(look==Look.Original)Picture() else Picture(look,settings.strength(look)))
                                }
                            },shape=RoundedCornerShape(if(active)16.dp else 28.dp),
                                color=if(active)cs.primary else cs.surfaceContainerHighest,modifier=Modifier.weight(1f)){
                                Row(Modifier.heightIn(min=48.dp).padding(8.dp),verticalAlignment=Alignment.CenterVertically,
                                    horizontalArrangement=Arrangement.Center){
                                    if(active){Symbol(Glyph.CHECK,size=20.dp);Spacer(Modifier.width(4.dp))}
                                    Text(look.name,style=MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
                Text(if(original)"Previewing the unfiltered picture." else mode.look.description,
                    Modifier.padding(horizontal=8.dp,vertical=4.dp),style=MaterialTheme.typography.bodyMedium)
                if(!mode.direct){
                    Row(Modifier.padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        FilledTonalButton(onClick={original=!original}){
                            Text(if(original)"After" else "Before")
                        }
                        Text("Strength",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                        RollingNumber("$amount%",MaterialTheme.typography.labelLarge)
                    }
                    val slider=remember{SliderState(amount.toFloat(),trackRange=1f..100f)}
                    var pending by remember(mode.look){mutableIntStateOf(amount)}
                    SideEffect { slider.value=amount.toFloat() }
                    Slider(state=slider,onValueChange={
                        val n=it.roundToInt()
                        pending=n
                        if(n!=amount)change(mode.copy(strength=n))
                    },enabled=!original,onValueChangeFinished={settings.saveStrength(mode.look,pending)},
                        modifier=Modifier.semantics{contentDescription="Effect strength"})
                }
                if(mode.direct)Text("Each video starts in Original. TV remembers the strength of each preset.",
                    Modifier.padding(horizontal=8.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun playbackInfo(local:ExoPlayer,decoder:String?,rate:Float,look:Look,limited:Boolean):List<Pair<String,String>> {
    val video=local.videoFormat
    val fps=(video?.frameRate ?: 0f)*local.playbackParameters.speed
    val counters=local.videoDecoderCounters
    counters?.ensureUpdated()
    return buildList{
        video?.let{add("Video" to it.streamLabel())}
        add("Decoder" to (decoder ?: "Not available"))
        add("Picture" to if(look==Look.Original)"Original · Direct" else "${look.name} · GPU")
        if(rate>0)add("Display" to "${decimal(rate)} Hz"+if(fitsCadence(rate,fps))" · Matches video" else "")
        counters?.let {add("Frames" to "${it.renderedOutputBufferCount} rendered · ${it.droppedBufferCount} dropped")}
        local.audioFormat?.let{add("Audio" to listOfNotNull(it.trackLabel(0),it.sampleMimeType?.substringAfter('/')).joinToString(" · "))}
        if(limited)add("Power" to "Battery Saver or thermal limits active")
    }
}

@Composable internal fun InfoDrawer(info:List<Pair<String,String>>,close:()->Unit){
    PlayerDrawer("Playback info",close){
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
            info.forEachIndexed{i,(label,value)->FamilyRow(RowPlace(i==0,i==info.lastIndex),label,value)}
        }
    }
}

@Composable internal fun GestureHint(text:String){
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(top=76.dp),contentAlignment=Alignment.TopCenter){
        Surface(shape=MaterialTheme.shapes.extraLarge,color=MaterialTheme.colorScheme.inverseSurface){
            Text(text,style=MaterialTheme.typography.titleMedium,modifier=Modifier.padding(horizontal=20.dp,vertical=10.dp))
        }
    }
}
