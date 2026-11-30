@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package ua.olex.tv

import android.Manifest
import android.app.PictureInPictureParams
import android.app.Presentation
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Bundle
import android.os.IBinder
import android.view.*
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.*
import androidx.media3.extractor.metadata.Chapter
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.google.android.gms.cast.framework.CastContext
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import kotlinx.coroutines.*
import ua.olex.tv.ui.*
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerActivity:ComponentActivity(),DisplayManager.DisplayListener {
    private lateinit var phone:PlayerView
    private lateinit var panel:ComposeView
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private var presentation:Presentation?=null
    private var television:PlayerView?=null
    private var service:Playback?=null
    private var player by mutableStateOf<Player?>(null)
    private var bound=false
    private var pip=false
    private var show by mutableStateOf(true)
    private var menu by mutableStateOf<String?>(null)
    private var status by mutableStateOf<String?>(null)
    private var actuallyPlaying by mutableStateOf(false)
    private var remote by mutableStateOf(false)
    private var attached by mutableStateOf(false)
    private var title by mutableStateOf("")
    private var revision by mutableIntStateOf(0)
    private var groups by mutableStateOf(Tracks.EMPTY)
    private var chapters by mutableStateOf(emptyList<Marker>())
    private var incomingMetadata:Metadata?=null
    private var nextUp by mutableIntStateOf(0)
    private var countdown:Job?=null
    private val hide=Runnable {
        if(actuallyPlaying && !remote && !attached && menu==null && status==null)show=false
    }
    private val permission=registerForActivityResult(ActivityResultContracts.RequestPermission()){
        if(it)connect() else status="Allow local network access to find your TV."
    }
    private val connection=object:ServiceConnection {
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            val s=(binder as Playback.Access).playback
            service=s
            observe(s.player)
            routeDisplay(force=true)
            s.open(intent.dataString,null,::fail)
        }
        override fun onServiceDisconnected(name:ComponentName){
            player?.removeListener(listener)
            service=null;player=null;phone.player=null;television?.player=null
            fail("Playback service disconnected.")
        }
    }
    private val listener=object:Player.Listener {
        override fun onMediaItemTransition(item:MediaItem?,reason:Int){
            incomingMetadata=null;chapters=emptyList();status=null
        }
        override fun onMetadata(metadata:Metadata){
            if((0 until metadata.length()).any{metadata[it] is Chapter}) {
                incomingMetadata=metadata;chapters=markers(groups,metadata)
            }
        }
        override fun onEvents(p:Player,events:Player.Events){
            if(events.contains(Player.EVENT_TRACKS_CHANGED)){groups=p.currentTracks;chapters=markers(groups,incomingMetadata)}
            title=p.mediaMetadata.title?.toString().orEmpty()
            actuallyPlaying=p.isPlaying
            remote=p.deviceInfo.playbackType==DeviceInfo.PLAYBACK_TYPE_REMOTE
            phone.keepScreenOn=actuallyPlaying && !remote
            television?.keepScreenOn=actuallyPlaying
            if(events.contains(Player.EVENT_IS_PLAYING_CHANGED) || events.contains(Player.EVENT_DEVICE_INFO_CHANGED))reveal()
            if(events.contains(Player.EVENT_POSITION_DISCONTINUITY) || events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) ||
                events.contains(Player.EVENT_TIMELINE_CHANGED))revision++
            if(events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)){
                cancelNext()
                if(p.playbackState==Player.STATE_ENDED)startNext()
            }
            if(events.contains(Player.EVENT_PLAYER_ERROR))p.playerError?.let{ error->
                fail(when(error.errorCode){
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES->"This video requires an unsupported hardware decoder."
                    PlaybackException.ERROR_CODE_IO_NO_PERMISSION->"File access expired. Open the file or choose its folder again."
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND->"Video unavailable. Check the source and try again."
                    else->"Playback stopped. ${error.errorCodeName}"
                })
            }
            val videos=groups.groups.filter{it.type==C.TRACK_TYPE_VIDEO}
            if(videos.isNotEmpty() && videos.none{it.isSupported} && !remote){
                if(p.playWhenReady)p.pause()
                fail("No supported hardware decoder for this video.")
            }
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.insetsController?.apply{
            hide(android.view.WindowInsets.Type.systemBars())
            systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        volumeControlStream=AudioManager.STREAM_MUSIC
        phone=PlayerView(this).apply{useController=false}
        panel=ComposeView(this).apply{setContent{AppTheme{PowerAware{Controls()}}}}
        setContentView(FrameLayout(this).apply{addView(phone);addView(panel)})
        gestures()
        bound=bindService(Intent(this,Playback::class.java).setAction(Playback.BIND),connection,BIND_AUTO_CREATE)
        if(!bound)fail("Playback service is unavailable.")
    }
    override fun onStart(){super.onStart();displays.registerDisplayListener(this,null);routeDisplay()}
    override fun onStop(){
        displays.unregisterDisplayListener(this)
        cancelNext()
        if(!isChangingConfigurations && !remote && !pip)player?.pause()
        service?.checkpoint()
        super.onStop()
    }
    override fun onDestroy(){
        panel.removeCallbacks(hide)
        player?.removeListener(listener)
        phone.player=null;television?.player=null;presentation?.dismiss()
        if(bound)unbindService(connection)
        super.onDestroy()
    }
    override fun onDisplayAdded(displayId:Int)=routeDisplay()
    override fun onDisplayRemoved(displayId:Int)=routeDisplay()
    override fun onDisplayChanged(displayId:Int)=routeDisplay()
    private fun observe(p:Player){
        player?.removeListener(listener)
        player=p;p.addListener(listener)
        groups=p.currentTracks;chapters=markers(groups,incomingMetadata)
        title=p.mediaMetadata.title?.toString().orEmpty();actuallyPlaying=p.isPlaying
        remote=p.deviceInfo.playbackType==DeviceInfo.PLAYBACK_TYPE_REMOTE
        revision++
    }
    private fun routeDisplay(force:Boolean=false){
        val s=service ?: return
        val display=displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
        if(!force && display?.displayId==presentation?.display?.displayId)return
        television?.player=null;presentation?.dismiss();television=null;presentation=null
        phone.player=null
        phone.subtitleView?.let{v->
            for(i in v.childCount-1 downTo 0)if(v.getChildAt(i) is AssSubtitleView)v.removeViewAt(i)
        }
        if(display!=null) {
            val dest=Presentation(this,display)
            val view=PlayerView(dest.context).apply{useController=false}
            dest.setContentView(view)
            try { dest.show();presentation=dest;television=view }
            catch(_:WindowManager.InvalidDisplayException){dest.dismiss();fail("The external display is no longer available.")}
        }
        attached=television!=null
        (television ?: phone).apply{
            player=s.player
            subtitleView?.withAssSupport(s.subs)
            keepScreenOn=actuallyPlaying && !remote
        }
        reveal()
    }
    private fun cancelNext(){countdown?.cancel();countdown=null;nextUp=0}
    private fun startNext(){
        val current=service?.current ?: return
        countdown=lifecycleScope.launch {
            val next=withContext(Dispatchers.IO){next(current,(application as TVApp).db.all().items)} ?: return@launch
            reveal()
            for(i in 5 downTo 1){nextUp=i;delay(1000)}
            nextUp=0
            intent.data=android.net.Uri.parse(next.id)
            service?.open(next.id,next.path.substringAfterLast('/'),::fail)
        }
    }
    private fun reveal(){
        if(!::panel.isInitialized)return
        show=!pip
        panel.importantForAccessibility=if(pip) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        panel.removeCallbacks(hide)
        if(show && actuallyPlaying)panel.postDelayed(hide,4000)
    }
    private fun fail(message:String){status=message;reveal()}
    private fun connect(){
        val s=service ?: return
        fail("Finding Cast devices...")
        val task=runCatching{CastContext.getSharedInstance(this,Dispatchers.IO.asExecutor())}.getOrElse{fail("Cast unavailable.");return}
        task.addOnCompleteListener(this){
            if(!it.isSuccessful || runCatching{s.attachCast()}.isFailure){fail("Cast unavailable.");return@addOnCompleteListener}
            observe(s.player);routeDisplay(true)
            status=if(MediaRouter2.getInstance(this).showSystemOutputSwitcher())null else "Output switcher unavailable."
        }
    }
    private fun startPip(){
        if(actuallyPlaying && !remote && !attached)enterPictureInPictureMode(PictureInPictureParams.Builder().build())
    }
    override fun onUserLeaveHint(){super.onUserLeaveHint();startPip()}
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode:Boolean,newConfig:Configuration){
        super.onPictureInPictureModeChanged(isInPictureInPictureMode,newConfig)
        pip=isInPictureInPictureMode
        menu=null
        reveal()
    }
    private fun seek(offset:Long){
        val p=player ?: return
        if(p.isCurrentMediaItemSeekable)p.seekTo((p.currentPosition+offset).coerceIn(0,p.duration.takeIf{it>0} ?: Long.MAX_VALUE))
        reveal()
    }
    private fun gestures(){
        val audio=getSystemService(AudioManager::class.java)
        var zoom=1f
        val scale=ScaleGestureDetector(this,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
            override fun onScale(detector:ScaleGestureDetector):Boolean{
                zoom=(zoom*detector.scaleFactor).coerceIn(.75f,1.5f)
                (television ?: phone).resizeMode=if(zoom>1.05f) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                return true
            }
        })
        var brightness=.5f
        var volume=0
        val touch=GestureDetector(this,object:GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e:MotionEvent):Boolean{
                brightness=window.attributes.screenBrightness.takeIf{it>=0} ?:
                    android.provider.Settings.System.getInt(contentResolver,android.provider.Settings.System.SCREEN_BRIGHTNESS,128).div(255f)
                volume=audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                return true
            }
            override fun onSingleTapConfirmed(e:MotionEvent):Boolean{
                if(show && !attached && !remote && status==null)show=false else reveal()
                return true
            }
            override fun onDoubleTap(e:MotionEvent):Boolean{seek(if(e.x<phone.width/2) -10000 else 10000);return true}
            override fun onScroll(first:MotionEvent?,last:MotionEvent,dx:Float,dy:Float):Boolean{
                if(first==null || scale.isInProgress || last.pointerCount>1 || abs(first.x-last.x)>abs(first.y-last.y))return false
                val amount=(first.y-last.y)/phone.height.coerceAtLeast(1)
                if(first.x<phone.width/2)window.attributes=window.attributes.apply{screenBrightness=(brightness+amount).coerceIn(.01f,1f)}
                else {
                    val max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val value=(volume+max*amount).roundToInt().coerceIn(0,max)
                    if(value!=audio.getStreamVolume(AudioManager.STREAM_MUSIC))audio.setStreamVolume(AudioManager.STREAM_MUSIC,value,0)
                }
                return true
            }
        })
        phone.setOnTouchListener{_,event->scale.onTouchEvent(event);touch.onTouchEvent(event);true}
    }
    @Composable private fun Controls(){
        if(!show)return
        val p=player
        val s=service
        val page=menu
        BackHandler(page!=null){menu=null;reveal()}
        if(page!=null && p!=null && s!=null){
            val close={menu=null;reveal()}
            when(page){
                "Speed"->{
                    val speeds=listOf(.5f,.75f,1f,1.25f,1.5f,2f)
                    ChoicePage(page,speeds.map{"$it x"},speeds.indexOf(p.playbackParameters.speed),close){p.setPlaybackSpeed(speeds[it])}
                }
                "Chapters"->ChoicePage(page,chapters.map(Marker::name),chapters.indexOfLast{it.start<=p.currentPosition},close){i->chapters.getOrNull(i)?.let{p.seekTo(it.start)}}
                else->{
                    val type=if(page=="Audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
                    val choices=groups.groups.filter{it.type==type}.flatMap{g->(0 until g.length).filter{g.isTrackSupported(it)}.map{g to it}}
                    val subtitles=type==C.TRACK_TYPE_TEXT
                    val labels=choices.mapIndexed{i,(g,t)->g.getTrackFormat(t).let{ listOfNotNull(it.label,it.language).distinct().joinToString(" · ").ifBlank{"Track ${i+1}"} }}
                    val active=choices.indexOfFirst{(g,i)->g.isTrackSelected(i)}
                    ChoicePage(page,if(subtitles) listOf("Off")+labels else labels,if(subtitles) active+1 else active,close,
                        if(labels.isEmpty()) "No tracks available." else null){
                        val choice=choices.getOrNull(it-if(subtitles) 1 else 0)
                        s.select(type,choice?.first,choice?.second ?: 0)
                    }
                }
            }
            return
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)){
            Surface(Modifier.align(Alignment.TopStart),shape=MaterialTheme.shapes.extraLarge,color=MaterialTheme.colorScheme.surfaceContainer){
                Row(Modifier.padding(4.dp),verticalAlignment=Alignment.CenterVertically){
                    RoundAction("Back",Glyph.BACK){finish()}
                    Text(title,Modifier.widthIn(max=320.dp).padding(horizontal=12.dp),style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            if(status!=null)Surface(Modifier.align(Alignment.Center),shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainerHighest){
                Column(Modifier.widthIn(max=360.dp).padding(16.dp)){
                    Text(status.orEmpty())
                    TextButton(onClick={status=null;reveal()}){Text("Dismiss")}
                }
            }
            if(p!=null)Surface(Modifier.align(Alignment.BottomCenter),shape=MaterialTheme.shapes.extraLarge,color=MaterialTheme.colorScheme.surfaceContainer){
                Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)){
                    if(attached || remote)Text(if(remote) "Playing on TV" else "External display",Modifier.padding(start=8.dp),style=MaterialTheme.typography.labelMedium)
                    if(nextUp>0)TextButton(onClick=::cancelNext){Text("Next episode in $nextUp · Cancel")}
                    Timeline(p,actuallyPlaying,revision,chapters,::reveal)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically){
                        FilledTonalButton(onClick={
                            if(p.isPlaying)p.pause() else {if(p.playbackState==Player.STATE_ENDED)p.seekTo(0);p.play()};reveal()
                        }){Text(if(actuallyPlaying) "Pause" else "Play")}
                        listOf("Audio","Subtitles","Speed").forEach{label->TextButton(onClick={menu=label}){Text(label)}}
                        if(chapters.isNotEmpty())TextButton(onClick={menu="Chapters"}){Text("Chapters")}
                        TextButton(onClick=::startPip,enabled=actuallyPlaying && !remote && !attached){Text("PiP")}
                        TextButton(onClick={
                            if(checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)==PackageManager.PERMISSION_GRANTED)connect()
                            else permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                        }){Text("Cast")}
                    }
                }
            }
        }
    }
}
internal data class Marker(val start:Long,val end:Long,val name:String){
    val skip: String? get()=when{
        Regex("""(?i)^(op\d*|intro|opening)\b.*""").matches(name)->"Skip intro"
        Regex("""(?i)^(ed\d*|outro|ending|credits|end credits)\b.*""").matches(name)->"Skip outro"
        else->null
    }
}
internal fun markers(t:Tracks,extra:Metadata?):List<Marker> =
    (t.groups.flatMap{g->(0 until g.length).mapNotNull{g.getTrackFormat(it).metadata}}+listOfNotNull(extra))
        .flatMap{m->(0 until m.length()).mapNotNull{m[it] as? Chapter}}
        .filter{!it.isHidden && it.startTimeMs>=0}.distinctBy{it.startTimeMs}.sortedBy{it.startTimeMs}
        .mapIndexed{i,c->Marker(c.startTimeMs,c.endTimeMs,c.title?.value ?: "Chapter ${i+1}")}
@Composable private fun Timeline(p:Player,playing:Boolean,revision:Int,chapters:List<Marker>,touch:()->Unit){
    var elapsed by remember(p){mutableLongStateOf(p.currentPosition)}
    var drag by remember(p){mutableStateOf<Float?>(null)}
    val duration=p.duration
    LaunchedEffect(p,playing,revision){do{elapsed=p.currentPosition;if(playing)delay(500)}while(playing)}
    if(duration<=0)return
    val i=chapters.indexOfLast{it.start<=elapsed}
    chapters.getOrNull(i)?.let{c->
        val end=c.end.takeIf{it>c.start} ?: chapters.getOrNull(i+1)?.start ?: duration
        val label=c.skip
        if(label!=null && end>elapsed)TextButton(onClick={p.seekTo(end);touch()}){Text(label)}
    }
    val preview=drag
    val id=p.currentMediaItem?.mediaId
    if(preview!=null && id!=null && p.deviceInfo.playbackType==DeviceInfo.PLAYBACK_TYPE_LOCAL)
        LocalFrame(id,((preview*duration).toLong()/5000)*5000,Modifier.size(144.dp,80.dp))
    Slider(drag ?: (elapsed.toFloat()/duration).coerceIn(0f,1f),{drag=it;touch()},
        enabled=p.isCurrentMediaItemSeekable,onValueChangeFinished={drag?.let{p.seekTo((it*duration).toLong())};drag=null;touch()})
}
