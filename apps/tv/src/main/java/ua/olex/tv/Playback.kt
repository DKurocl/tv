@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ua.olex.tv

import androidx.core.net.toUri

import android.app.PendingIntent
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.RemoteCastPlayer
import io.github.peerless2012.ass.media.*
import io.github.peerless2012.ass.media.kt.*
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import kotlinx.coroutines.*
import java.util.concurrent.Executors

class Playback:MediaSessionService() {
    inner class Access:Binder(){val playback get()=this@Playback}
    private val access=Access()
    private val db get()=(application as TVApp).db
    private val jobs=CoroutineScope(Dispatchers.Main.immediate+SupervisorJob())
    private val writer=Executors.newSingleThreadExecutor()
    private lateinit var session:MediaSession
    lateinit var local:ExoPlayer
        private set
    lateinit var player:Player
        private set
    lateinit var subs:AssHandler
        private set
    var current:Entry?=null
        private set
    private var languages=Languages()
    private data class OpenVideo(val entry:Entry,val pref:Languages,val pos:Long,val text:List<SubtitleFile>)
    private var loading:Job?=null
    private data class Progress(val id:String,val position:Long,val length:Long,val ended:Boolean)
    private var lastProgress:Progress?=null
    internal val sleep=SleepTimer(jobs){
        loading?.cancel()
        player.pause()
    }
    private val lan by lazy { LanMediaServer(this) }
    internal var picture by mutableStateOf(Picture())
        private set
    internal var decoder by mutableStateOf<String?>(null)
        private set
    private var effect:PictureEffect?=null
    internal var onPlayerChanged:(()->Unit)?=null
    override fun onCreate() {
        super.onCreate()
        createLocal(Picture())
        val library=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        session=MediaSession.Builder(this,local).setSessionActivity(library).build()
        addSession(session)
        player.addListener(events)
    }
    private fun createLocal(mode:Picture){
        subs=AssHandler(AssRenderType.OVERLAY_CANVAS,AssHandlerConfig(cacheSize=32,maxRenderPixels=1920*1080))
        val parser=AssSubtitleParserFactory(subs)
        val extractor=DefaultExtractorsFactory().withAssMkvSupport(parser,subs)
        val media=DefaultMediaSourceFactory(DefaultDataSource.Factory(this),extractor).setSubtitleParserFactory(parser)
        val renderers=DefaultRenderersFactory(this).setMediaCodecSelector { mime,secure,tunnel ->
            val list=MediaCodecSelector.DEFAULT.getDecoderInfos(mime,secure,tunnel)
            if(MimeTypes.isVideo(mime)) list.filter { it.hardwareAccelerated && !it.softwareOnly } else list
        }
        local=ExoPlayer.Builder(this).setRenderersFactory(renderers.withAssSupport(subs)).setMediaSourceFactory(media)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .setWakeMode(C.WAKE_MODE_LOCAL).setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(AudioAttributes.DEFAULT,true).build()
        subs.init(local)
        decoder=null
        local.addAnalyticsListener(object:AnalyticsListener{
            override fun onVideoDecoderInitialized(eventTime:AnalyticsListener.EventTime,decoderName:String,
                initializedTimestampMs:Long,initializationDurationMs:Long){decoder=decoderName}
            override fun onVideoDecoderReleased(eventTime:AnalyticsListener.EventTime,decoderName:String){decoder=null}
        })
        picture=mode
        effect=if(mode.direct)null else PictureEffect(mode).also{local.setVideoEffects(listOf(it))}
        player=local
    }

    // Media3 creates a video graph before prepare. An empty list still leaves that graph active.
    // Cross the direct/GL boundary once, retaining the MediaSession, tracks and play intent.
    internal fun setPicture(mode:Picture,reopen:Boolean=true) {
        if(player.deviceInfo.playbackType==DeviceInfo.PLAYBACK_TYPE_REMOTE || mode==picture)return
        if(!mode.direct && pictureLimit(local.videoFormat,false,false,false)!=null)return
        if(!mode.direct && effect!=null){
            picture=mode
            compare(false)
            return
        }
        val owner=player
        val old=local
        val oldSubs=subs
        val item=old.currentMediaItem ?: return
        val position=old.currentPosition
        val start=old.playWhenReady && old.playbackState!=Player.STATE_ENDED
        val params=old.trackSelectionParameters
        val speed=old.playbackParameters
        val volume=old.volume
        owner.removeListener(events)
        createLocal(mode)
        local.trackSelectionParameters=params
        local.playbackParameters=speed
        local.volume=volume
        session.player=local
        player.addListener(events)
        onPlayerChanged?.invoke()
        // A local CastPlayer owns both of its delegates, including the old decoder.
        owner.release()
        oldSubs.release()
        if(reopen){
            local.setMediaItem(item,position)
            local.prepare()
            local.playWhenReady=start
        }
    }
    internal fun compare(original:Boolean){
        val active=effect ?: return
        active.update(if(original)Picture() else picture)
        if(!local.isPlaying && local.playbackState==Player.STATE_READY)local.setVideoEffects(VideoFrameProcessor.REDRAW)
    }
    private val events=object:Player.Listener {
        override fun onIsPlayingChanged(playing:Boolean){ if(!playing && player.playbackState!=Player.STATE_ENDED) checkpoint() }
        override fun onPlaybackStateChanged(state:Int){
            if(state==Player.STATE_ENDED) {
                checkpoint()
                if(sleep.stopAtEnd())player.pause()
            }
        }
        override fun onPositionDiscontinuity(oldPosition:Player.PositionInfo,newPosition:Player.PositionInfo,reason:Int){
            if(reason==Player.DISCONTINUITY_REASON_SEEK) checkpoint()
        }
        override fun onDeviceInfoChanged(deviceInfo:DeviceInfo){ if(deviceInfo.playbackType==DeviceInfo.PLAYBACK_TYPE_LOCAL) lan.stop() }
    }
    fun attachCast() {
        if(player!==local)return
        if(effect!=null)setPicture(Picture())
        val remote=RemoteCastPlayer.Builder(this).setMediaItemConverter(LanMediaItemConverter(lan)).build()
        val cast=CastPlayer.Builder(this).setLocalPlayer(local).setRemotePlayer(remote).build()
        local.removeListener(events);player=cast;session.player=cast;cast.addListener(events)
    }
    fun open(id:String?,label:String?,failure:(String)->Unit) {
        if(id!=null && player.currentMediaItem?.mediaId==id)return
        checkpoint();loading?.cancel()
        loading=jobs.launch {
            try {
                val (entry,pref,pos,text)=withContext(Dispatchers.IO) {
                    val v=if(id==null) db.resume() ?: error("Nothing to continue yet.")
                    else db.find(id) ?: run {
                        val uri=id.toUri()
                        val name=label ?: contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                            if(it.moveToFirst()) it.getString(0) else null
                        } ?: uri.lastPathSegment.orEmpty()
                        Names.parse(id,Source("handoff","Open with",null),name).also(db::save)
                    }
                    OpenVideo(v,db.pref(v.series),db.mark(v.id)?.resume ?: 0L,db.subtitles(v.id))
                }
                if(current?.id!=entry.id && sleep.option==SleepOption.End)sleep.set(SleepOption.Off)
                if(effect!=null && current?.id!=entry.id)setPicture(Picture(),reopen=false)
                current=entry;languages=pref
                player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setPreferredAudioLanguage(pref.audio).setPreferredTextLanguage(pref.text).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,pref.off).build()
                val uri=entry.id.toUri()
                val resume=Intent(this@Playback,PlayerActivity::class.java).setData(uri).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                session.setSessionActivity(PendingIntent.getActivity(this@Playback,0,resume,PendingIntent.FLAG_IMMUTABLE))
                val mime=contentResolver.getType(uri) ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.path.substringAfterLast('.').lowercase())
                val subtitles=text.map{file->
                    MediaItem.SubtitleConfiguration.Builder(file.uri.toUri()).setMimeType(file.mime)
                        .setLanguage(file.language).setLabel(file.name)
                        .setSelectionFlags(if(file.forced)C.SELECTION_FLAG_FORCED else 0).build()
                }
                player.setMediaItem(MediaItem.Builder().setMediaId(entry.id).setUri(uri).setMimeType(mime).setSubtitleConfigurations(subtitles)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(listOf(entry.title,entry.caption).filter(String::isNotEmpty).joinToString(" · "))
                        .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO).build()).build(),pos)
                player.prepare();player.play()
            } catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e.localizedMessage ?: "File unavailable.")}
        }
    }
    fun select(type:Int,g:Tracks.Group?,index:Int){
        val lang=g?.getTrackFormat(index)?.language
        val pref=if(type==C.TRACK_TYPE_AUDIO) languages.copy(audio=lang) else languages.copy(text=lang,off=g==null)
        languages=pref
        val params=player.trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type,g==null)
        g?.let { params.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup,index)) }
        player.trackSelectionParameters=params.build()
        current?.series?.let { series -> writer.execute { db.save(series,pref) } }
    }
    fun checkpoint(){
        val id=player.currentMediaItem?.mediaId ?: return
        val pos=player.currentPosition
        val length=player.duration
        val ended=player.playbackState==Player.STATE_ENDED
        if(length<=0)return
        val snapshot=Progress(id,pos,length,ended)
        if(snapshot==lastProgress)return
        lastProgress=snapshot
        writer.execute { db.save(id,pos,length,ended); ContinueWidget.refresh(this) }
    }
    override fun onBind(intent:Intent):IBinder?=if(intent.action==BIND) access else super.onBind(intent)
    override fun onGetSession(controllerInfo:MediaSession.ControllerInfo)=if(controllerInfo.isTrusted || controllerInfo.packageName==packageName) session else null
    override fun onUpdateNotification(session:MediaSession,startInForegroundRequired:Boolean){
        if(player.isPlaying || player.playWhenReady && player.playbackState==Player.STATE_BUFFERING) super.onUpdateNotification(session,startInForegroundRequired)
        else {stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
    }
    override fun onDestroy(){
        onPlayerChanged=null
        checkpoint()
        jobs.cancel()
        player.removeListener(events)
        removeSession(session)
        session.release()
        player.release()
        subs.release()
        lan.stop()
        writer.shutdown()
        super.onDestroy()
    }
    companion object {const val BIND="ua.olex.tv.BIND"}
}
