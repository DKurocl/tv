package ua.olex.tv

import androidx.core.net.toUri

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.PowerManager
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import ua.olex.family.LocalPowerSave
import java.io.File
import java.security.MessageDigest

internal fun hash(text:String)=MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString(""){"%02x".format(it)}
private object Frames {
    private const val MAX_DISK=20L*1024*1024
    private val lock=Semaphore(1)
    private val memory=object:LruCache<String,Bitmap>(3*1024*1024){
        override fun sizeOf(key:String,value:Bitmap)=value.byteCount
    }
    fun get(key:String)=memory.get(key)
    suspend fun read(ctx:Context,id:String,time:Long,key:String)=lock.withPermit {
        withContext(Dispatchers.IO) {
            memory.get(key)?.let{return@withContext it}
            val folder=File(ctx.cacheDir,"frames").apply{mkdirs()}
            val target=File(folder,key)
            val cached=if(target.isFile)BitmapFactory.decodeFile(target.path) else null
            if(cached!=null){target.setLastModified(System.currentTimeMillis());memory.put(key,cached);return@withContext cached}
            val power=ctx.getSystemService(PowerManager::class.java)
            if(power.isPowerSaveMode || power.currentThermalStatus>=PowerManager.THERMAL_STATUS_MODERATE)return@withContext null
            val job = currentCoroutineContext().job
            // Lifecycle and thermal changes cancel this job. Keep Binder calls out of the codec loop.
            val frame = try {
                HardwareFrame.read(ctx, id.toUri(), time) { job.isActive }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                android.util.Log.w("TV","Preview unavailable: ${e.javaClass.simpleName}")
                null
            } ?: return@withContext null
            ensureActive()
            memory.put(key,frame)
            try{
                val temp=File.createTempFile("poster",".tmp",folder)
                try{if(temp.outputStream().use{frame.compress(Bitmap.CompressFormat.WEBP_LOSSY,72,it)})temp.renameTo(target)}
                finally{temp.delete()}
                val files=folder.listFiles().orEmpty()
                var bytes=files.sumOf(File::length)
                for(old in files.sortedBy(File::lastModified)){
                    if(bytes<=MAX_DISK)break
                    val size=old.length()
                    if(old.delete())bytes-=size
                }
            }catch(e:java.io.IOException){android.util.Log.w("TV","Could not cache preview",e)}
            frame
        }
    }
}
@Composable internal fun LocalFrame(id:String,ms:Long,modifier:Modifier=Modifier) {
    val powerSave=LocalPowerSave.current
    if(id.toUri().authority==MEDIA_AUTHORITY || powerSave)return
    val ctx=LocalContext.current.applicationContext
    val key=remember(id,ms){hash("$id\n$ms")}
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val frame by produceState(Frames.get(key),key,lifecycle){
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            value=Frames.get(key)
            if(value==null){delay(150);value=Frames.read(ctx,id,ms,key)}
        }
    }
    frame?.let{Image(it.asImageBitmap(),null,modifier,contentScale=ContentScale.Crop)}
}
