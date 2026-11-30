package ua.olex.tv

import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.Window
import kotlin.math.abs
import kotlin.math.roundToInt

/** Only votes while this SurfaceView is presenting local video. */
internal class DisplayCadence:SurfaceHolder.Callback {
    private var view:SurfaceView?=null
    private var window:Window?=null
    private var vote=0f
    private var lastRequest:Float?=null
    fun route(target:SurfaceView?,targetWindow:Window?) {
        if(view===target && window===targetWindow)return
        clear()
        view?.holder?.removeCallback(this)
        view=target;window=targetWindow
        target?.holder?.addCallback(this)
        request()
    }
    fun update(fps:Float,playbackSpeed:Float,active:Boolean) {
        val effective=fps*playbackSpeed
        vote=if(active && effective.isFinite() && effective in 5f..240f)effective else 0f
        request()
    }
    private fun clear(){
        val surface=view?.holder?.surface
        if(surface?.isValid==true && lastRequest!=null && lastRequest!=0f)
            surface.setFrameRate(0f,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
        if(lastRequest!=null)setMode(0)
        lastRequest=null
    }
    private fun setMode(id:Int){
        val target=window ?: return
        val attr=target.attributes
        if(attr.preferredDisplayModeId==id)return
        attr.preferredDisplayModeId=id
        target.attributes=attr
    }
    private fun request(){
        val target=view ?: return
        val surface=target.holder.surface
        if(!surface.isValid || lastRequest==vote)return
        surface.setFrameRate(vote,if(vote>0)Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE else Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
            Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
        val display=target.display
        val current=display?.mode
        val sameSize=display?.supportedModes.orEmpty().filter{current!=null && it.physicalWidth==current.physicalWidth && it.physicalHeight==current.physicalHeight}
        val best=if(vote==0f)null else sameSize.filter{fitsCadence(it.refreshRate,vote)}.minByOrNull(Display.Mode::getRefreshRate)
        setMode(best?.modeId ?: 0)
        lastRequest=vote
    }
    override fun surfaceCreated(holder:SurfaceHolder){lastRequest=null;request()}
    override fun surfaceChanged(holder:SurfaceHolder,format:Int,width:Int,height:Int){request()}
    override fun surfaceDestroyed(holder:SurfaceHolder){setMode(0);lastRequest=null}
}
internal fun fitsCadence(refresh:Float,contentFps:Float):Boolean {
    if(!refresh.isFinite() || !contentFps.isFinite() || contentFps<=0 || refresh<contentFps-.12f)return false
    val multiple=(refresh/contentFps).roundToInt()
    return multiple>=1 && abs(refresh-contentFps*multiple)<=.15f
}
