@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package ua.olex.tv

import androidx.core.net.toUri

import android.Manifest
import android.annotation.SuppressLint
import android.graphics.Rect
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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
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
    private val cadence=DisplayCadence()
    private val preferences by lazy { PlaybackSettings(this) }
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private var presentation:Presentation?=null
    private var television:PlayerView?=null
    private var service:Playback?=null
    private var player by mutableStateOf<Player?>(null)
    private var bound=false
    private var pip by mutableStateOf(false)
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
    private var upcoming by mutableStateOf<Entry?>(null)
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
            updatePip()
            updateCadence()
            if(events.contains(Player.EVENT_IS_PLAYING_CHANGED) || events.contains(Player.EVENT_DEVICE_INFO_CHANGED))reveal()
            if(events.contains(Player.EVENT_POSITION_DISCONTINUITY) || events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) ||
                events.contains(Player.EVENT_TIMELINE_CHANGED) || events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED))revision++
            if(events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)){
                cancelNext()
                if(p.playbackState==Player.STATE_ENDED && p.playWhenReady)startNext()
            }
            if(!p.playWhenReady)cancelNext()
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
        panel=ComposeView(this).apply{
            setContent { AppTheme { PowerAware {
                val skip=LocalPowerSave.current || pip
                val motion=MaterialTheme.motionScheme
                AnimatedVisibility(
                    visible=show,
                    enter=fadeIn(if(skip)snap() else motion.defaultEffectsSpec()),
                    exit=fadeOut(if(skip)snap() else motion.fastEffectsSpec()),
                ){Controls()}
            } } }
        }
        setContentView(FrameLayout(this).apply{addView(phone);addView(panel)})
        phone.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> updatePip() }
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
        cadence.route(null,null)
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
        cadence.route(null,null)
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
        val video=television ?: phone
        video.apply{
            player=s.player
            subtitleView?.withAssSupport(s.subs)
            keepScreenOn=actuallyPlaying && !remote
        }
        cadence.route(video.videoSurfaceView as? SurfaceView,presentation?.window ?: window)
        updatePip()
        updateCadence()
        reveal()
    }
    private fun updateCadence() {
        val p=player ?: return
        val format=service?.local?.videoFormat
        val fps=format?.frameRate ?: 0f
        cadence.update(fps,p.playbackParameters.speed,actuallyPlaying && !remote)
    }
    private fun cancelNext(){countdown?.cancel();countdown=null;nextUp=0;upcoming=null}
    private fun playNext(){
        val next=upcoming ?: return
        cancelNext()
        intent.data=next.id.toUri()
        service?.open(next.id,next.path.substringAfterLast('/'),::fail)
    }
    private fun startNext(){
        if(!preferences.autoplay)return
        val current=service?.current ?: return
        countdown=lifecycleScope.launch {
            upcoming=withContext(Dispatchers.IO){
                val library=(application as TVApp).db.all()
                next(current,library.items,library.marks)
            } ?: return@launch
            menu=null
            reveal()
            for(i in 5 downTo 1){nextUp=i;delay(1000)}
            playNext()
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
    private fun pipParams():PictureInPictureParams {
        val rect=Rect()
        val params=PictureInPictureParams.Builder().setAutoEnterEnabled(preferences.automaticPip && actuallyPlaying && !remote && !attached)
        if(phone.getGlobalVisibleRect(rect) && !rect.isEmpty)params.setSourceRectHint(rect)
        return params.build()
    }
    private fun updatePip(){
        if(!pip && ::phone.isInitialized)setPictureInPictureParams(pipParams())
    }
    private fun startPip(){
        if(actuallyPlaying && !remote && !attached)enterPictureInPictureMode(pipParams())
    }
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
    @SuppressLint("ClickableViewAccessibility") // GestureDetector calls performClick for a confirmed tap.
    private fun gestures(){
        phone.setOnClickListener {
            if(show && !attached && !remote && status==null)show=false else reveal()
        }
        phone.contentDescription="Video. Tap for controls."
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
                return phone.performClick()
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
        val p=player
        val s=service
        val page=menu
        BackHandler(page!=null){menu=null;reveal()}
        if(page!=null && p!=null && s!=null){
            val close={menu=null;reveal()}
            when(page){
                "Sleep timer"->SleepPage(s.sleep,close)
                "Speed"->{
                    val speeds=listOf(.5f,.75f,1f,1.25f,1.5f,2f)
                    ChoicePage(page,speeds.map{"$it x"},speeds.indexOf(p.playbackParameters.speed),close,closeOnPick=true){p.setPlaybackSpeed(speeds[it])}
                }
                "Chapters"->ChoicePage(page,chapters.map(Marker::name),chapters.indexOfLast{it.start<=p.currentPosition},close,closeOnPick=true){i->chapters.getOrNull(i)?.let{p.seekTo(it.start)}}
                else->{
                    val type=if(page=="Audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
                    val choices=groups.groups.filter{it.type==type}.flatMap{g->(0 until g.length).filter{g.isTrackSupported(it)}.map{g to it}}
                    val subtitles=type==C.TRACK_TYPE_TEXT
                    val labels=choices.mapIndexed{i,(g,t)->g.getTrackFormat(t).let{ listOfNotNull(it.label,it.language).distinct().joinToString(" · ").ifBlank{"Track ${i+1}"} }}
                    val active=choices.indexOfFirst{(g,i)->g.isTrackSelected(i)}
                    ChoicePage(page,if(subtitles) listOf("Off")+labels else labels,if(subtitles) active+1 else active,close,
                        if(labels.isEmpty()) "No tracks available." else null,closeOnPick=true){
                        val choice=choices.getOrNull(it-if(subtitles) 1 else 0)
                        s.select(type,choice?.first,choice?.second ?: 0)
                    }
                }
            }
            return
        }
        val playbackState=revision.let { p?.playbackState }
        PlayerPanel(
            PlayerPanelState(title,p!=null,actuallyPlaying,p?.isCurrentMediaItemSeekable==true,remote,attached,
                playbackState==Player.STATE_BUFFERING || p?.currentMediaItem==null,nextUp,status,chapters.isNotEmpty(),p?.playbackParameters?.speed ?: 1f,
                upcoming?.caption.orEmpty(),s?.sleep?.let { sleepLabel(it) },playbackState==Player.STATE_ENDED),
            back=::finish,dismiss={status=null;reveal()},toggle={
                if(p?.isPlaying==true)p.pause()
                else if(p!=null){
                    if(p.playbackState==Player.STATE_ENDED)p.seekTo(0)
                    if(p.playerError!=null)p.prepare()
                    p.play()
                }
                reveal()
            },seek=::seek,openPage={menu=it},pip=::startPip,cast={
                if(checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)==PackageManager.PERMISSION_GRANTED)connect()
                else permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            },cancelNext=::cancelNext,playNext=::playNext,
        ){if(p!=null)Timeline(p,actuallyPlaying && show,revision,chapters,::reveal)}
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
        LocalFrame(id,(preview.toLong()/5000)*5000,Modifier.size(144.dp,80.dp))
    ScrubBar(drag?.toLong() ?: elapsed,duration,p.isCurrentMediaItemSeekable,
        onDrag={drag=it;touch()},committed={drag?.let{p.seekTo(it.toLong())};drag=null;touch()})
}
