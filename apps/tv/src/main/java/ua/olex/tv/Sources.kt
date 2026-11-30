package ua.olex.tv

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

private suspend fun scanDocuments(ctx:Context,src:Source):List<Entry> {
    val tree=Uri.parse(src.id)
    val queue=ArrayDeque<Pair<String,String>>()
    queue.add(Docs.getTreeDocumentId(tree) to src.label)
    val seen=hashSetOf<String>()
    val items=mutableListOf<Entry>()
    val columns=arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE)
    val power=ctx.getSystemService(PowerManager::class.java)
    while(queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        check(power.currentThermalStatus<PowerManager.THERMAL_STATUS_SEVERE) { "Scan paused while the phone cools down." }
        val (id,path)=queue.removeFirst()
        if(!seen.add(id)) continue
        val c=ctx.contentResolver.query(Docs.buildChildDocumentsUriUsingTree(tree,id),columns,null,null,null) ?: error("Source unavailable")
        c.use {
            while(it.moveToNext()) {
                val child=it.getString(0) ?: continue
                val name=it.getString(1) ?: continue
                val mime=it.getString(2)
                if(mime==Document.MIME_TYPE_DIR) queue.add(child to "$path/$name")
                else if(mime?.startsWith("video/")==true || Names.video(name)) items+=Names.parse(Docs.buildDocumentUriUsingTree(tree,child).toString(),src,"$path/$name")
            }
            check(!it.extras.getBoolean(Docs.EXTRA_LOADING)) { "Source is loading. Refresh to retry." }
            check(it.extras.getString(Docs.EXTRA_ERROR)==null) { "Source is offline." }
        }
    }
    return items
}
data class Shelf(val library:Library=Library(),val busy:Boolean=true,val issues:List<String> = emptyList())
class LibraryModel(app:Application):AndroidViewModel(app) {
    private val ctx=app as TVApp
    val state=MutableStateFlow(Shelf())
    private var scan:Job?=null
    fun reload(rescan:Boolean) {
        scan?.cancel()
        scan=viewModelScope.launch {
            val cached=withContext(Dispatchers.IO){ctx.db.all()}
            state.value=Shelf(cached,rescan && cached.sources.isNotEmpty())
            if(!rescan)return@launch
            val issues=mutableListOf<String>()
            for(s in cached.sources) {
                try {
                    withContext(Dispatchers.IO) {
                        val entries=scanDocuments(ctx,s)
                        ensureActive()
                        ctx.db.replace(s,entries)
                    }
                } catch(e:CancellationException){throw e}
                catch(e:Exception){issues+="${s.label}: ${e.localizedMessage ?: "Source unavailable"}"}
            }
            state.value=Shelf(withContext(Dispatchers.IO){ctx.db.all()},false,issues)
        }
    }
    fun pauseScanning(){scan?.cancel()}
    fun add(uri:Uri,section:Section?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val name=Docs.getTreeDocumentId(uri).substringAfterLast(':').substringAfterLast('/').ifBlank{"Storage"}
                    ctx.db.save(Source(uri.toString(),name,section))
                }
                reload(true)
            } catch(e:SecurityException){state.value=state.value.copy(issues=listOf("Folder access was denied."))}
        }
    }
    fun remove(s:Source) {
        scan?.cancel()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ctx.db.replace(s,null)
                runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(s.id),Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            reload(false)
        }
    }
    fun toggle(e:Entry) { viewModelScope.launch {
        withContext(Dispatchers.IO) {
            val p=ctx.db.mark(e.id)
            ctx.db.save(e.id,0,p?.duration ?: 0,p?.watched!=true)
        }
        reload(false)
    } }
}
