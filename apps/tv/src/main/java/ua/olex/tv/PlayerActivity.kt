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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.*
import androidx.media3.extractor.metadata.Chapter
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.google.android.gms.cast.framework.CastContext
import io.github.peerless2012.ass.media.kt.withAssSupport
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import kotlinx.coroutines.*
import ua.olex.family.*
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerActivity:ComponentActivity(),DisplayManager.DisplayListener {
    private lateinit var phone:PlayerView
    private lateinit var panel:ComposeView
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
    private var locked by mutableStateOf(false)
    private var zoomed by mutableStateOf(false)
    private var hint by mutableStateOf<String?>(null)
    private val clearHint=Runnable{hint=null}
    private var normalSpeed:Float?=null
    private val rebind:()->Unit={
        endBoost()
        service?.let{observe(it.player);routeDisplay(force=true)}
    }
    private var status by mutableStateOf<String?>(null)
    private var actuallyPlaying by mutableStateOf(false)
    private var remote by mutableStateOf(false)
    private var attached by mutableStateOf(false)
    private var title by mutableStateOf("")
    private var mediaId by mutableStateOf<String?>(null)
    private var revision by mutableIntStateOf(0)
    private var groups by mutableStateOf(Tracks.EMPTY)
    private var incomingMetadata by mutableStateOf<Metadata?>(null)
    private val chapters by derivedStateOf { markers(groups,incomingMetadata) }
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
            s.onPlayerChanged=rebind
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
            incomingMetadata=null;status=null
            mediaId=item?.mediaId
        }
        override fun onMetadata(metadata:Metadata){
            if((0 until metadata.length()).any{metadata[it] is Chapter}) {
                incomingMetadata=metadata
            }
        }
        override fun onEvents(p:Player,events:Player.Events){
            if(events.contains(Player.EVENT_TRACKS_CHANGED)){groups=p.currentTracks}
            title=p.mediaMetadata.title?.toString().orEmpty()
            actuallyPlaying=p.isPlaying
            remote=p.deviceInfo.playbackType==DeviceInfo.PLAYBACK_TYPE_REMOTE
            phone.keepScreenOn=actuallyPlaying && !remote && !attached
            television?.keepScreenOn=actuallyPlaying
            if(events.containsAny(Player.EVENT_IS_PLAYING_CHANGED,Player.EVENT_DEVICE_INFO_CHANGED)){
                if(remote)locked=false
                updatePip()
                reveal()
            }
            if(events.containsAny(Player.EVENT_POSITION_DISCONTINUITY,Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_TIMELINE_CHANGED,Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,Player.EVENT_TRACKS_CHANGED,
                Player.EVENT_VIDEO_SIZE_CHANGED,Player.EVENT_RENDERED_FIRST_FRAME))revision++
            if(events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)){
                cancelNext()
                if(p.playbackState==Player.STATE_ENDED){
                    locked=false
                    menu=null
                    if(p.playWhenReady)startNext()
                }
            }
            if(!p.playWhenReady)cancelNext()
            if(events.contains(Player.EVENT_PLAYER_ERROR))p.playerError?.let{ error->
                val s=service
                if(s!=null && !s.picture.direct && (error.errorCode==PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ||
                    error.errorCode==PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED)){
                    panel.post{
                        if(player===p && !isDestroyed){
                            s.setPicture(Picture())
                            fail("Picture effects unavailable. Restored original video.")
                        }
                    }
                    return
                }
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
            setContent { FamilyTheme(dark=true) { PowerAware {
                val skip=LocalPowerSave.current || pip
                val s=player?.let{service}
                LaunchedEffect(s,skip,attached,s?.picture){
                    if((skip || attached) && s!=null && !s.picture.direct)s.setPicture(Picture())
                }
                BackHandler(locked){locked=false;reveal()}
                val motion=MaterialTheme.motionScheme
                if(!pip && skip && show)Controls()
                if(!skip){
                    val opacity=animateFloatAsState(if(show)1f else 0f,
                        if(show)motion.defaultEffectsSpec() else motion.fastEffectsSpec(),label="Playback controls")
                    val fading by remember { derivedStateOf { opacity.value>0f } }
                    if(show || fading)Box(Modifier.fillMaxSize().graphicsLayer { alpha=opacity.value }){Controls()}
                }
                if(!pip)hint?.let{GestureHint(it)}
                if(preferences.skipIntros && s!=null){
                    val id=mediaId
                    if(id!=null)key(id){IntroControl(s,id)}
                }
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
        endBoost()
        displays.unregisterDisplayListener(this)
        cancelNext()
        if(!isChangingConfigurations && !remote && !pip)player?.pause()
        service?.checkpoint()
        super.onStop()
    }
    override fun onDestroy(){
        panel.removeCallbacks(hide)
        panel.removeCallbacks(clearHint)
        if(service?.onPlayerChanged===rebind)service?.onPlayerChanged=null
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
        p.currentMediaItem?.let{mediaId=it.mediaId}
        groups=p.currentTracks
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
        if(attached){locked=false;phone.keepScreenOn=false}
        val video=television ?: phone
        video.apply{
            player=s.player
            resizeMode=if(zoomed)AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            subtitleView?.withAssSupport(s.subs)
            keepScreenOn=actuallyPlaying && !remote
        }
        updatePip()
        reveal()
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
                (application as TVApp).db.following(current)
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
    private fun fail(message:String){locked=false;menu=null;status=message;reveal()}
    private fun connect(){
        val s=service ?: return
        endBoost()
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
        endBoost()
        pip=isInPictureInPictureMode
        menu=null
        reveal()
    }
    private fun seek(offset:Long){
        val p=player ?: return
        if(p.isCurrentMediaItemSeekable)p.seekTo((p.currentPosition+offset).coerceIn(0,p.duration.takeIf{it>0} ?: Long.MAX_VALUE))
        reveal()
    }
    private fun feedback(text:String){
        hint=text
        panel.removeCallbacks(clearHint)
        panel.postDelayed(clearHint,950)
    }
    private fun zoom(fill:Boolean){
        if(fill==zoomed)return
        zoomed=fill
        phone.resizeMode=if(fill)AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
        feedback(if(fill)"Fill screen" else "Fit to screen")
    }
    private fun endBoost(){
        val speed=normalSpeed ?: return
        normalSpeed=null
        player?.setPlaybackSpeed(speed)
        hint=null
    }
    @SuppressLint("ClickableViewAccessibility") // GestureDetector calls performClick for a confirmed tap.
    private fun gestures(){
        phone.setOnClickListener {
            if(show && !attached && !remote && status==null)show=false else reveal()
        }
        phone.contentDescription="Video. Tap for controls."
        val audio=getSystemService(AudioManager::class.java)
        var span=1f
        var multi=false
        val scale=ScaleGestureDetector(this,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
            override fun onScaleBegin(detector:ScaleGestureDetector):Boolean{span=1f;return true}
            override fun onScale(detector:ScaleGestureDetector):Boolean{
                span*=detector.scaleFactor
                if(span>1.08f || span<.92f)zoom(span>1f)
                return true
            }
        }).apply{isQuickScaleEnabled=false}
        var brightness:Float?=null
        var volume:Int?=null
        var maxVolume=0
        var lastVolume=0
        var horizontal:Boolean?=null
        var origin=0L
        var target:Long?=null
        fun enabled()=!locked && !remote && !attached && !pip && status==null && menu==null && nextUp==0
        val touch=GestureDetector(this,object:GestureDetector.SimpleOnGestureListener(){
            override fun onDown(e:MotionEvent):Boolean{
                brightness=null;volume=null;horizontal=null;target=null;multi=false
                return true
            }
            override fun onSingleTapConfirmed(e:MotionEvent)=phone.performClick()
            override fun onDoubleTap(e:MotionEvent):Boolean{
                if(enabled() && player?.isCurrentMediaItemSeekable==true){
                    val forward=e.x>=phone.width/2
                    seek(if(forward)10000 else -10000)
                    feedback(if(forward)"+10 s" else "-10 s")
                }
                return true
            }
            override fun onLongPress(e:MotionEvent){
                val p=player ?: return
                if(!enabled() || multi || !p.isPlaying || !preferences.holdToSpeed || p.playbackParameters.speed>=2f)return
                normalSpeed=p.playbackParameters.speed
                p.setPlaybackSpeed(2f)
                phone.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                panel.removeCallbacks(clearHint)
                hint="2×"
            }
            override fun onScroll(first:MotionEvent?,last:MotionEvent,dx:Float,dy:Float):Boolean{
                val p=player ?: return false
                if(!enabled() || first==null || multi || normalSpeed!=null)return false
                val distance=last.x-first.x
                if(horizontal==null){
                    horizontal=abs(distance)>abs(first.y-last.y)
                    origin=p.currentPosition
                }
                if(horizontal==true){
                    if(!p.isCurrentMediaItemSeekable || p.duration<=0)return false
                    val fraction=distance/phone.width.coerceAtLeast(1)
                    val pos=(origin+(fraction*minOf(p.duration,120000L)).toLong()).coerceIn(0,p.duration)
                    target=pos
                    feedback(clock(pos))
                    return true
                }
                if(!preferences.verticalGestures)return false
                val amount=(first.y-last.y)/phone.height.coerceAtLeast(1)
                if(first.x<phone.width/2){
                    val base=brightness ?: (window.attributes.screenBrightness.takeIf{it>=0} ?:
                        android.provider.Settings.System.getInt(contentResolver,android.provider.Settings.System.SCREEN_BRIGHTNESS,128)/255f)
                    brightness=base
                    val level=(base+amount).coerceIn(.01f,1f)
                    window.attributes=window.attributes.apply{screenBrightness=level}
                    feedback("Brightness  ${(level*100).roundToInt()}%")
                }else{
                    if(volume==null){
                        maxVolume=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        lastVolume=audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                        volume=lastVolume
                    }
                    val value=((volume ?: 0)+maxVolume*amount).roundToInt().coerceIn(0,maxVolume)
                    if(value!=lastVolume){
                        audio.setStreamVolume(AudioManager.STREAM_MUSIC,value,0)
                        lastVolume=value
                    }
                    feedback("Volume  $value / $maxVolume")
                }
                return true
            }
        })
        phone.setOnTouchListener{_,event->
            if(event.pointerCount>1){multi=true;target=null;endBoost()}
            if(enabled())scale.onTouchEvent(event)
            touch.onTouchEvent(event)
            if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL){
                if(event.actionMasked==MotionEvent.ACTION_UP && enabled())target?.let {player?.seekTo(it);reveal()}
                target=null
                endBoost()
            }
            true
        }
    }
    @Composable private fun IntroControl(s:Playback,id:String){
        var handled by remember{mutableStateOf(false)}
        val messages=remember{Messages()}
        val p=s.local
        val chapter=remember(chapters){introChapter(chapters)}
        val active=actuallyPlaying && !remote && p.isCurrentMediaItemSeekable
        DisposableEffect(p,chapter,active,handled){
            fun skip(){
                if(chapter==null || handled || p!==s.local || p.currentMediaItem?.mediaId!=id || !p.isPlaying)return
                if(p.currentPosition !in chapter.start until chapter.end || chapter.end>=p.duration)return
                handled=true
                p.seekTo(chapter.end)
                if(!pip && !locked)messages.show("Intro skipped","Replay"){
                    val current=player
                    if(current?.currentMediaItem?.mediaId==id)current.seekTo(chapter.start)
                }
            }
            // Schedule on the media clock. Seeking back after a skip must allow the opening to play.
            val message=if(active && !handled && chapter!=null && chapter.end<p.duration){
                if(p.currentPosition>=chapter.start){
                    skip()
                    null
                }else p.createMessage{_,_->skip()}.setLooper(p.applicationLooper).setPosition(chapter.start).send()
            }else null
            onDispose{message?.cancel()}
        }
        if(!pip && !locked && menu==null)Box(Modifier.fillMaxSize().safeDrawingPadding()){
            MessageHost(messages,Modifier.align(androidx.compose.ui.Alignment.BottomCenter),above=if(show)116.dp else 12.dp)
        }
    }
    @Composable private fun Controls(){
        val p=player
        val s=service
        val page=menu
        val playbackState=revision.let { p?.playbackState }
        BackHandler(page!=null){menu=null;reveal()}
        if(page!=null && p!=null && s!=null){
            val close={menu=null;reveal()}
            when(page){
                "Picture"->PictureDrawer(s.picture,pictureLimit(s.local.videoFormat,LocalPowerSave.current,remote,attached),close,s::compare){s.setPicture(it)}
                "Playback info"->InfoDrawer(if(remote)listOf("Output" to "Cast receiver")
                    else playbackInfo(s.local,s.decoder,phone.display?.refreshRate ?: 0f,s.picture.look,LocalPowerSave.current),close)
                "Sleep timer"->SleepPage(s.sleep,close)
                "Speed"->{
                    val speeds=listOf(.5f,.75f,1f,1.1f,1.25f,1.5f,1.75f,2f)
                    PlayerChoices(page,speeds.map{"$it x"},speeds.indexOf(p.playbackParameters.speed),close){p.setPlaybackSpeed(speeds[it])}
                }
                "Chapters"->PlayerChoices(page,chapters.map{"${clock(it.start)}  ·  ${it.name}"},chapters.indexOfLast{it.start<=p.currentPosition},close){i->chapters.getOrNull(i)?.let{p.seekTo(it.start)}}
                else->{
                    val type=if(page=="Audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
                    val choices=groups.groups.filter{it.type==type}.flatMap{g->(0 until g.length).filter{g.isTrackSupported(it)}.map{g to it}}
                    val subtitles=type==C.TRACK_TYPE_TEXT
                    val labels=choices.mapIndexed{i,(g,t)->g.getTrackFormat(t).trackLabel(i)}
                    val active=choices.indexOfFirst{(g,i)->g.isTrackSelected(i)}
                    PlayerChoices(page,if(subtitles) listOf("Off")+labels else labels,if(subtitles) active+1 else active,close,
                        if(labels.isEmpty()) "No tracks available." else null){
                        val choice=choices.getOrNull(it-if(subtitles) 1 else 0)
                        s.select(type,choice?.first,choice?.second ?: 0)
                    }
                }
            }
            return
        }
        PlayerPanel(
            PlayerPanelState(title,p!=null,actuallyPlaying,p?.isCurrentMediaItemSeekable==true,remote,attached,
                playbackState==Player.STATE_BUFFERING || p?.currentMediaItem==null,nextUp,status,chapters.isNotEmpty(),p?.playbackParameters?.speed ?: 1f,
                upcoming?.caption.orEmpty(),s?.sleep?.let { sleepLabel(it) },playbackState==Player.STATE_ENDED,
                if(remote)"" else s?.local?.videoFormat?.streamLabel().orEmpty(),s?.picture?.look ?: Look.Original,zoomed,locked),
            back=::finish,dismiss={status=null;reveal()},toggle={
                if(p?.isPlaying==true)p.pause()
                else if(p!=null){
                    if(p.playbackState==Player.STATE_ENDED)p.seekTo(0)
                    if(p.playerError!=null)p.prepare()
                    p.play()
                }
                reveal()
            },seek=::seek,openPage={action->
                when(action){
                    "Lock"->{locked=true;reveal()}
                    "Unlock"->{locked=false;reveal()}
                    "Zoom"->{zoom(!zoomed);reveal()}
                    else->menu=action
                }
            },pip=::startPip,cast={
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
private val introName=Regex("""(?i)(?:opening(?: theme| credits)?|intro|op)\s*\d*""")
internal fun introChapter(chapters:List<Marker>):Marker? {
    val index=chapters.indexOfFirst{introName.matches(it.name.trim())}
    val intro=chapters.getOrNull(index) ?: return null
    val next=chapters.getOrNull(index+1)?.start
    val end=intro.end.takeIf{it>intro.start} ?: next ?: return null
    if(next!=null && end>next)return null
    return intro.copy(end=end)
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
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle,p,playing,revision,drag!=null){
        if(drag==null)lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            do{elapsed=p.currentPosition;if(playing)delay(500)}while(playing)
        }
    }
    if(duration<=0)return
    val i=chapters.indexOfLast{it.start<=elapsed}
    chapters.getOrNull(i)?.let{c->
        val end=c.end.takeIf{it>c.start} ?: chapters.getOrNull(i+1)?.start ?: duration
        val label=c.skip
        if(label!=null && end>elapsed)FamilyButton(label,{p.seekTo(end);touch()})
    }
    val preview=drag
    val id=p.currentMediaItem?.mediaId
    if(!p.playWhenReady && preview!=null && id!=null && p.deviceInfo.playbackType==DeviceInfo.PLAYBACK_TYPE_LOCAL)
        LocalFrame(id,(preview.toLong()/5000)*5000,Modifier.size(144.dp,80.dp))
    ScrubBar(drag?.toLong() ?: elapsed,duration,p.isCurrentMediaItemSeekable,
        onDrag={drag=it;touch()},committed={drag?.let{p.seekTo(it.toLong())};drag=null;touch()})
}
