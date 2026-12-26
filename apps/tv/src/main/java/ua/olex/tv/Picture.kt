@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ua.olex.tv

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import java.io.IOException

internal enum class Look(val description:String,val contrast:Float=0f,val color:Float=0f,
    val warmth:Float=0f,val lift:Float=0f,val detail:Float=0f) {
    Original("Direct playback. No video filter."),
    Cinema("Warm whites and deeper contrast.",.16f,-.05f,.065f),
    Anime("Crisper outlines and richer color.",.07f,.12f,detail=.42f),
    Clarity("Bring out texture in softer video.",.04f,detail=.72f),
    Shadows("Lift dark scenes while keeping blacks.",-.08f,lift=.105f),
    Night("Softer contrast and warmer highlights.",-.12f,-.08f,.22f,-.06f),
}

internal data class Picture(val look:Look=Look.Original,val strength:Int=100) {
    init {require(strength in 0..100)}
    val direct get()=look==Look.Original || strength==0
    fun settings():FloatArray {
        val mix=strength/100f
        return floatArrayOf(look.contrast*mix,look.color*mix,look.warmth*mix,look.lift*mix,look.detail*mix)
    }
}

internal fun Format.isHdr()=ColorInfo.isTransferHdr(colorInfo) || sampleMimeType==MimeTypes.VIDEO_DOLBY_VISION ||
    colorInfo?.hdrStaticInfo!=null

internal fun pictureLimit(format:Format?,limited:Boolean,casting:Boolean,external:Boolean):String?=when{
    casting->"Picture is controlled by the Cast receiver."
    external->"External displays use the original picture."
    limited->"Original while Save power, Battery Saver or heat protection is active."
    format==null->"Waiting for video information."
    format.drmInitData!=null->"Protected video uses direct playback."
    format.isHdr()->"HDR stays in its original color space."
    else->null
}

/** A single program for the session. Changing a preset updates uniforms without recompiling. */
internal class PictureEffect(picture:Picture):GlEffect {
    @Volatile private var values=picture.settings()
    fun update(picture:Picture){values=picture.settings()}

    override fun toGlShaderProgram(context:Context,useHdr:Boolean):BaseGlShaderProgram {
        if(useHdr)throw VideoFrameProcessingException("HDR requires direct playback")
        val gl=try{GlProgram(context,R.raw.picture_vertex,R.raw.picture_fragment)}
        catch(e:IOException){throw VideoFrameProcessingException(e)}
        catch(e:GlUtil.GlException){throw VideoFrameProcessingException(e)}
        gl.setBufferAttribute("aPosition",GlUtil.getNormalizedCoordinateBounds(),GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        return object:BaseGlShaderProgram(false,1) {
            private var applied:FloatArray?=null
            override fun configure(inputWidth:Int,inputHeight:Int):Size {
                gl.setFloatsUniform("uStep",floatArrayOf(1f/inputWidth,1f/inputHeight))
                return Size(inputWidth,inputHeight)
            }
            override fun drawFrame(inputTexId:Int,presentationTimeUs:Long){
                try {
                    val current=values
                    if(applied!==current){
                        gl.setFloatsUniform("uColor",current.copyOf(4))
                        gl.setFloatUniform("uDetail",current[4])
                        applied=current
                    }
                    gl.use()
                    gl.setSamplerTexIdUniform("uVideo",inputTexId,0)
                    gl.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4)
                    GlUtil.checkGlError()
                }catch(e:GlUtil.GlException){throw VideoFrameProcessingException(e,presentationTimeUs)}
            }
            override fun release(){
                try{super.release()}finally{
                    try{gl.delete()}catch(e:GlUtil.GlException){throw VideoFrameProcessingException(e)}
                }
            }
        }
    }
}
