package ua.olex.tv

import androidx.core.net.toUri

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
import java.util.Locale

private suspend fun scanDocuments(ctx:Context,src:Source):IndexSnapshot {
    val tree=src.id.toUri()
    val queue=ArrayDeque<Pair<String,String>>()
    queue.add(Docs.getTreeDocumentId(tree) to src.label)
    val seen=hashSetOf<String>()
    val items=mutableListOf<Entry>()
    val captions=mutableMapOf<String,List<SubtitleFile>>()
    val columns=arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE)
    val power=ctx.getSystemService(PowerManager::class.java)
    while(queue.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        check(power.currentThermalStatus<PowerManager.THERMAL_STATUS_SEVERE) { "Scan paused while the phone cools down." }
        val (id,path)=queue.removeFirst()
        if(!seen.add(id)) continue
        val c=ctx.contentResolver.query(Docs.buildChildDocumentsUriUsingTree(tree,id),columns,null,null,null) ?: error("Source unavailable")
        val videos=mutableListOf<Entry>()
        val text=mutableListOf<Pair<String,String>>()
        c.use {
            while(it.moveToNext()) {
                val child=it.getString(0) ?: continue
                val name=it.getString(1) ?: continue
                val mime=it.getString(2)
                if(mime==Document.MIME_TYPE_DIR) queue.add(child to "$path/$name")
                else{
                    val uri=Docs.buildDocumentUriUsingTree(tree,child).toString()
                    if(mime?.startsWith("video/")==true || Names.video(name))videos+=Names.parse(uri,src,"$path/$name")
                    else if(SubtitleNames.mime(name)!=null)text+=uri to name
                }
            }
            check(!it.extras.getBoolean(Docs.EXTRA_LOADING)) { "Source is loading. Refresh to retry." }
            check(it.extras.getString(Docs.EXTRA_ERROR)==null) { "Source is offline." }
        }
        items+=videos
        val byStem=videos.groupBy{it.path.substringAfterLast('/').substringBeforeLast('.').lowercase(Locale.ROOT)}
        val matches=mutableMapOf<String,MutableList<SubtitleFile>>()
        for((uri,name) in text){
            val stem=name.substringBeforeLast('.').lowercase(Locale.ROOT)
            val siblings=generateSequence(stem){it.substringBeforeLast('.',"").takeIf(String::isNotEmpty)}
                .firstNotNullOfOrNull(byStem::get).orEmpty()
            for(video in siblings){
                val subtitle=SubtitleNames.match(video.path.substringAfterLast('/'),uri,name) ?: continue
                matches.getOrPut(video.id,::mutableListOf).add(subtitle)
            }
        }
        captions.putAll(matches)
    }
    return IndexSnapshot(items,captions)
}
data class Shelf(val library:Library=Library(),val busy:Boolean=true,val issues:List<String> = emptyList(),val initialized:Boolean=false)
class LibraryModel(app:Application):AndroidViewModel(app) {
    private val ctx=app as TVApp
    val state=MutableStateFlow(Shelf())
    private var scan:Job?=null
    private val catalogIO=Dispatchers.IO.limitedParallelism(1)
    private var loadedCatalog=-1L
    private var loadedHistory=-1L

    private suspend fun snapshot():Library {
        val version=ctx.db.catalogVersion
        val history=ctx.db.historyVersion.value
        val existing=state.value.library
        val result=when{
            version!=loadedCatalog->withContext(catalogIO){ctx.db.all()}
            history!=loadedHistory->existing.copy(marks=withContext(catalogIO){ctx.db.history()})
            else->existing
        }
        loadedCatalog=version
        loadedHistory=history
        return result
    }
    fun reload(rescan:Boolean,onlySource:String?=null) {
        scan?.cancel()
        scan=viewModelScope.launch {
            val cached=snapshot()
            state.value=Shelf(cached,rescan && cached.sources.isNotEmpty(),if(rescan)emptyList() else state.value.issues,true)
            // The player's final checkpoint can land after the library has already returned to the foreground.
            launch {
                ctx.db.historyVersion.collect { revision ->
                    if(revision!=loadedHistory){
                        val marks=withContext(catalogIO){ctx.db.history()}
                        val shelf=state.value
                        state.value=shelf.copy(library=shelf.library.copy(marks=marks))
                        loadedHistory=revision
                    }
                }
            }
            if(!rescan)return@launch
            val issues=mutableListOf<String>()
            for(s in cached.sources) {
                if(onlySource!=null && s.id!=onlySource)continue
                try {
                    withContext(Dispatchers.IO) {
                        val entries=if(s.id.startsWith(NETWORK_ID)) {
                            val config=Server.decode(Secrets(ctx).read(s.id) ?: error("Credentials unavailable."))
                            IndexSnapshot(scanNetwork(ctx,s,config))
                        } else scanDocuments(ctx,s)
                        ensureActive()
                        ctx.db.replaceIndex(s,entries)
                    }
                } catch(e:CancellationException){throw e}
                catch(e:Exception){issues+="${s.label}: ${e.localizedMessage ?: "Source unavailable"}"}
            }
            withContext(catalogIO){ContinueWidget.refresh(ctx)}
            state.value=Shelf(snapshot(),false,issues,true)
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
                reload(true,uri.toString())
            } catch(e:SecurityException){state.value=state.value.copy(issues=listOf("Folder access was denied."))}
        }
    }
    fun add(server:Server,label:String,section:Section?) {
        viewModelScope.launch {
            try {
                val id=NETWORK_ID+java.util.UUID.randomUUID()
                withContext(Dispatchers.IO){
                    val credentials=Secrets(ctx)
                    credentials.write(id,server.encode())
                    try{ctx.db.save(Source(id,label,section))}
                    catch(e:Exception){credentials.clear(id);throw e}
                }
                reload(true,id)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){state.value=state.value.copy(issues=listOf("Could not save the network source."))}
        }
    }
    fun remove(s:Source) {
        scan?.cancel()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                ctx.db.replace(s,null)
                if(s.id.startsWith(NETWORK_ID))Secrets(ctx).clear(s.id)
                else runCatching{ctx.contentResolver.releasePersistableUriPermission(s.id.toUri(),Intent.FLAG_GRANT_READ_URI_PERMISSION)}
                ContinueWidget.refresh(ctx)
            }
            reload(false)
        }
    }
    fun setSaved(e:Entry,saved:Boolean) { viewModelScope.launch {
        withContext(catalogIO){ctx.db.setSaved(e.titleId,saved)}
        val shelf=state.value
        val ids=shelf.library.watchlist
        state.value=shelf.copy(library=shelf.library.copy(watchlist=if(saved) ids+e.titleId else ids-e.titleId))
    } }
    fun toggle(e:Entry) { viewModelScope.launch {
        withContext(Dispatchers.IO) {
            val p=ctx.db.mark(e.id)
            ctx.db.save(e.id,0,p?.duration ?: 0,p?.watched!=true)
            ContinueWidget.refresh(ctx)
        }
    } }
}
