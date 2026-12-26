@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package ua.olex.tv

import androidx.core.net.toUri

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.olex.family.*

class MainActivity:ComponentActivity() {
    private val model by viewModels<LibraryModel>()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val reveal=RevealState(1f)
        SplashHandoff.install(this,reveal)
        setContent {
            val shelf by model.state.collectAsStateWithLifecycle()
            ReportDrawnWhen { shelf.initialized }
            FamilyTheme { PowerAware { Box(Modifier.splashReveal(reveal)){LibraryScreen(model,::openDocument,::play)} } }
        }
        if(savedInstanceState==null) handle(intent)
    }
    override fun onStart(){
        super.onStart()
        model.reload(false)
    }
    override fun onStop(){model.pauseScanning();super.onStop()}
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);handle(intent)}
    private fun handle(intent:Intent){
        val uri=when(intent.action){
            Intent.ACTION_VIEW->intent.data
            Intent.ACTION_SEND->intent.getParcelableExtra(Intent.EXTRA_STREAM,Uri::class.java)
            else->null
        } ?: return
        if(uri.scheme!="content" || uri.authority==packageName+".media")return
        if(intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION!=0)
            try{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
            catch(e:SecurityException){
                android.widget.Toast.makeText(this,"Temporary access. You may need to open this video again.",android.widget.Toast.LENGTH_LONG).show()
            }
        startActivity(Intent(this,PlayerActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    private fun openDocument(uri:Uri){
        handle(Intent(Intent.ACTION_VIEW,uri).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
    }
    private fun play(entry:Entry){
        startActivity(Intent(this,PlayerActivity::class.java).setData(entry.id.toUri()))
    }
}

@Composable internal fun RoundAction(label:String,glyph:Glyph,enabled:Boolean=true,run:()->Unit) {
    FilledTonalIconButton(onClick=run,enabled=enabled,shapes=IconButtonDefaults.shapes(),
        modifier=Modifier.size(48.dp).semantics { contentDescription=label }) { Symbol(glyph) }
}
private enum class Page { Settings, Playback, Posters, Network, Folder, Details, Status }

@Composable internal fun LibraryScreen(vm:LibraryModel,openDocument:(Uri)->Unit={},play:(Entry)->Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val library=state.library
    var current by rememberSaveable{mutableStateOf<Page?>(null)}
    var fromSettings by rememberSaveable{mutableStateOf(false)}
    var folderSection by rememberSaveable { mutableStateOf<String?>(null) }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf(ViewFilter.All) }
    val browseState=rememberLazyListState()
    val chipState=rememberScrollState()
    LaunchedEffect(mode,filter){browseState.scrollToItem(0)}
    var keyboard by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Source?>(null) }
    var marked by rememberSaveable { mutableStateOf<String?>(null) }
    val filePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->uri?.let(openDocument)}
    fun openVideo()=filePicker.launch(arrayOf("video/*"))
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if(it!=null)vm.add(it,folderSection?.let(Section::valueOf))
    }
    fun parent(page:Page?):Page?=when(page){
        Page.Playback,Page.Posters->Page.Settings
        Page.Network,Page.Folder->if(fromSettings)Page.Settings else null
        Page.Status->Page.Details
        else->null
    }
    fun back(){current=parent(current)}
    fun add(page:Page){fromSettings=current==Page.Settings;current=page}
    BackHandler(current==null && (filter!=null || mode!=ViewFilter.All)){
        if(filter!=null)filter=null else mode=ViewFilter.All
    }
    remove?.let { source ->
        FamilyDialog("Remove ${source.label}?",{remove=null},
            confirmButton={FamilyButton("Remove",{vm.remove(source);remove=null},kind=ButtonKind.TEXT)},
            dismissButton={FamilyButton("Cancel",{remove=null},kind=ButtonKind.TEXT)}){
            Text("Files and watch history are kept.")
        }
    }
    val items=library.items
    val selected=library.titles[selection].orEmpty()
    val groups=remember(library,mode,filter){library.browse(mode,filter)}
    LaunchedEffect(state.initialized,selected.isEmpty(),current){
        if(state.initialized && selected.isEmpty() && (current==Page.Details || current==Page.Status))current=null
    }
    PageHost(current,::parent,{if(it==null)0 else if(parent(it)==null)1 else 2},::back){shown->
        when(shown){
            Page.Playback->{PlaybackSettingsPage(::back);return@PageHost}
            Page.Posters->{ArtworkKeys(::back);return@PageHost}
            Page.Network->{
                SourceSettings(::back){server,label,section->vm.add(server,label,section);back()}
                return@PageHost
            }
            Page.Folder->{
                ChoicePage("Folder contents",listOf("Automatic")+Section.entries.map(Section::name),-1,::back){
                    folderSection=Section.entries.getOrNull(it-1)?.name
                    back()
                    picker.launch(null)
                }
                return@PageHost
            }
            Page.Status->{
                val entry=selected.firstOrNull{it.id==marked}
                if(entry==null){LaunchedEffect(shown){if(current==shown)back()};return@PageHost}
                val watched=library.marks[entry.id]?.watched==true
                PageScaffold(if(entry.episode!=null)"${entry.title}, ${entry.caption}" else entry.title,::back){
                    FamilyRow(RowPlace.Alone,if(watched)"Mark unwatched" else "Mark watched",null,
                        leading={Symbol(if(watched)Glyph.RESTORE else Glyph.CHECK)},onClick={vm.toggle(entry);back()})
                }
                return@PageHost
            }
            else->Unit
        }
        val settings=shown==Page.Settings
        val top=shown==null
        val members=if(shown==Page.Details)selected else emptyList()
        val page=if(settings)"Settings" else members.firstOrNull()?.title ?: "Library"
        val colors=MaterialTheme.colorScheme
        val showOpen=top && filter==null && (items.isNotEmpty() || library.sources.isNotEmpty())
        val fab=rememberFabState()
        val messages=remember{Messages()}
        PageScaffold(page,if(top)null else ::back,scroll=false,
            onRefresh=if(top && library.sources.isNotEmpty())({if(!state.busy)vm.reload(true)}) else null,
            busy=state.busy,
            floatingActionButton={if(showOpen)FamilyFab("Open video",Glyph.MOVIE,fab,::openVideo)},
            actions={
                if(top)HeaderAction(Glyph.SETTINGS,"Settings",{current=Page.Settings})
                else members.firstOrNull()?.let { entry ->
                    WatchlistAction(entry,entry.titleId in library.watchlist){vm.setSaved(entry,it)}
                }
            }){
            if(top && items.isNotEmpty())DirectorySearch("Search library",filter.orEmpty(),filter!=null,{filter=it},
                onOpen={filter="";keyboard=true},onClose={filter=null},
                requestKeyboard=keyboard,onKeyboardRequested={keyboard=false})
            if(top && items.isNotEmpty()){
                Row(Modifier.fillMaxWidth().horizontalScroll(chipState),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    ViewFilter.entries.forEach { choice -> FamilyChip(choice.name,choice==mode,{mode=choice}) }
                }
            }
            val load=if(state.busy && !state.initialized)Load.Loading else Load.Ready(library,state.busy)
            LoadHost(load,messages,Modifier.fillMaxSize().imePadding(),
                skeleton={LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=10.dp))},empty={}){
                LazyColumn(Modifier.fillMaxSize().then(if(showOpen)Modifier.fabScroll(fab) else Modifier)
                    .semantics { contentDescription="Library contents" },
                    state=if(top)browseState else rememberLazyListState(),
                    contentPadding=PaddingValues(bottom=if(showOpen)108.dp else 24.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    items(state.issues){Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(vertical=6.dp))}
                    when {
                        settings->{
                            item{FamilyRow(RowPlace.Alone,"Playback",null,leading={AccentDisc(Glyph.PLAY_ARROW,Accent.DISPLAY)},onClick={current=Page.Playback})}
                            item{GroupTitle("Library sources")}
                            itemsIndexed(state.library.sources,key={_,s->s.id}){i,s->
                                FamilyRow(RowPlace(i==0,false),s.label,s.section?.name ?: "Automatic",onClick={remove=s})
                            }
                            item{FamilyRow(RowPlace(state.library.sources.isEmpty(),true),"Add folder",null,leading={AccentDisc(Glyph.FOLDER,Accent.STORAGE)},onClick={add(Page.Folder)})}
                            item{FamilyRow(RowPlace.Alone,"Add network source","SMB, WebDAV or Jellyfin",leading={AccentDisc(Glyph.WIFI,Accent.CONNECTION)},onClick={add(Page.Network)})}
                            item{FamilyRow(RowPlace.Alone,"Posters and descriptions",null,leading={AccentDisc(Glyph.IMAGE,Accent.APPS)},onClick={current=Page.Posters})}
                            item{FamilyRow(RowPlace.Alone,"Refresh library",null,leading={AccentDisc(Glyph.REFRESH,Accent.BATTERY)},enabled=!state.busy,onClick={vm.reload(true)})}
                        }
                        members.isNotEmpty()->{
                            val target=library.resume.firstOrNull{it.titleId==selection}
                            val start=target ?: members.firstOrNull { it.season!=0 && library.marks[it.id]?.watched!=true } ?: members.first()
                            val markAtStart=library.marks[start.id]
                            val action=when{
                                (markAtStart?.resume ?: 0)>0->"Resume"
                                markAtStart?.watched==true->"Play again"
                                start.section==Section.Movies->"Play movie"
                                target!=null->"Play next"
                                else->"Start watching"
                            }
                            item{PlayCard(start,markAtStart,action,Modifier.fillMaxWidth()){play(start)}}
                            if(members.size==1)item{
                                val watched=markAtStart?.watched==true
                                FamilyRow(RowPlace.Alone,if(watched)"Mark unwatched" else "Mark watched",null,
                                    modifier=Modifier.padding(top=10.dp),
                                    leading={Symbol(if(watched)Glyph.RESTORE else Glyph.CHECK)},onClick={vm.toggle(start)})
                            }
                            item{ArtworkDetails(members.first())}
                            if(members.size>1)members.groupBy(Entry::season).forEach{(season,entries)->
                                if(season!=null)item{GroupTitle(if(season==0) "Specials" else "Season $season")}
                                itemsIndexed(entries,key={_,e->e.id}){i,e->
                                    val bookmark=library.marks[e.id]
                                    val title = when {
                                        e.episode!=null && e.last!=e.episode -> "Episodes ${e.episode}-${e.last}"
                                        e.episode != null -> "Episode ${e.episode}"
                                        else -> e.title
                                    }
                                    val summary=when {
                                        bookmark?.watched==true->"Watched"
                                        bookmark!=null && bookmark.resume>0->bookmark.left
                                        e==target->"Up next"
                                        else->e.year?.toString()
                                    }
                                    FamilyRow(RowPlace(i==0,i==entries.lastIndex),title,summary,
                                        leading={Symbol(if(bookmark?.watched==true)Glyph.CHECK else Glyph.PLAY_ARROW,filled=e==target,
                                            color=if(e==target)colors.primary else colors.onSurfaceVariant)},
                                        trailing={IconButton(onClick={marked=e.id;current=Page.Status},modifier=Modifier.semantics{contentDescription="Watch status, ${e.caption.ifBlank{e.title}}"}){Symbol(Glyph.MORE_VERT)}},
                                        onLongClick={marked=e.id;current=Page.Status},onClick={play(e)})
                                }
                            }
                        }
                        else->{
                            if(filter==null && mode==ViewFilter.All && library.resume.isNotEmpty()){
                                item{GroupTitle("Continue watching")}
                                item{ContinueShelf(library,play)}
                            }
                            if(groups.isNotEmpty() && filter==null && mode==ViewFilter.All)item{GroupTitle("All titles")}
                            itemsIndexed(groups,key={_,g->g.first().titleId}){i,g->
                                val e=g.first()
                                FamilyRow(RowPlace(i==0,i==groups.lastIndex),e.title,titleLine(g,library.marks),
                                    leading={Cover(e)},trailing={WatchlistAction(e,e.titleId in library.watchlist){vm.setSaved(e,it)}},
                                    onClick={selection=e.titleId;current=Page.Details})
                            }
                            if(groups.isEmpty() && !state.busy)item {
                                if(!filter.isNullOrBlank())Text("No matching titles.",Modifier.padding(16.dp))
                                else if(items.isNotEmpty() && mode!=ViewFilter.All)
                                    FamilyRow(RowPlace.Alone,if(mode==ViewFilter.Watchlist)"Star a title to watch later" else "All caught up",
                                        "Show all titles",leading={Symbol(if(mode==ViewFilter.Watchlist)Glyph.STAR else Glyph.CHECK)},onClick={mode=ViewFilter.All})
                                else if(library.sources.isNotEmpty())FamilyRow(RowPlace.Alone,"No videos found","Check your sources in Settings.",onClick={current=Page.Settings})
                                else EmptyShelf(::openVideo,{add(Page.Folder)},{add(Page.Network)})
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A library row's one line: a movie's year, a show's episode count, and how much of it is watched. */
internal fun titleLine(group:List<Entry>,marks:Map<String,Bookmark>):String {
    val first=group.first()
    val watched=group.count { marks[it.id]?.watched==true }
    if(first.section==Section.Movies) return listOfNotNull(first.year?.toString() ?: "Movie","Watched".takeIf { watched>0 }).joinToString(" · ")
    val episodes=if(group.size==1) "1 episode" else "${group.size} episodes"
    return when(watched){0->episodes;group.size->"$episodes · All watched";else->"$episodes · $watched watched"}
}
