package ua.olex.tv

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import java.io.FileNotFoundException
import java.util.Locale

class NetworkProvider:ContentProvider(){
    override fun onCreate()=true
    override fun getType(uri:Uri)=MimeTypeMap.getSingleton().getMimeTypeFromExtension(uri.lastPathSegment?.substringAfterLast('.')?.lowercase(Locale.ROOT))
        ?: "application/octet-stream"
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor{
        val cols=projection ?: arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(cols).apply{addRow(cols.map{if(it==OpenableColumns.DISPLAY_NAME)uri.lastPathSegment else null})}
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
        if(mode!="r")throw FileNotFoundException("Read only")
        val ctx=requireNotNull(context)
        val parts=uri.pathSegments
        val app=ctx.applicationContext as TVApp
        if(parts.size!=3 || app.db.find(uri.toString())?.source!=parts[0])throw FileNotFoundException("Entry no longer in the library")
        val media=try{
            val server=Server.decode(Secrets(ctx).read(parts[0]) ?: throw FileNotFoundException("Source removed"))
            openNetwork(server,parts[1])
        }catch(e:Exception){throw FileNotFoundException("Network source unavailable").also{it.initCause(e)}}
        val worker=HandlerThread("TV network file").apply{start()}
        val callback=object:ProxyFileDescriptorCallback(){
            override fun onGetSize()=media.length
            override fun onRead(offset:Long,size:Int,data:ByteArray):Int=
                try{media.read(offset,size,data)}catch(e:Exception){throw ErrnoException("read",OsConstants.EIO,e)}
            override fun onRelease(){try{media.close()}finally{worker.quitSafely()}}
        }
        return try{ctx.getSystemService(StorageManager::class.java)
            .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY,callback,Handler(worker.looper))}
        catch(e:Exception){callback.onRelease();throw e}
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri=throw UnsupportedOperationException()
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException()
}
