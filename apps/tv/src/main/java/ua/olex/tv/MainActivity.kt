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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.olex.tv.ui.*

class MainActivity:ComponentActivity() {
    private val model by viewModels<LibraryModel>()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        installSplash(this)
        setContent {
            val shelf by model.state.collectAsStateWithLifecycle()
            ReportDrawnWhen { shelf.initialized }
            AppTheme { PowerAware { LibraryScreen(model,::openDocument,::play) } }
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
@Composable internal fun AppHeader(title:String,back:(()->Unit)?=null,actions:@Composable RowScope.()->Unit={}) {
    Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        if(back!=null)RoundAction("Back",Glyph.BACK,run=back)
        if(LocalPowerSave.current)
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
        else{
            val motion=MaterialTheme.motionScheme
            AnimatedContent(title,Modifier.weight(1f),label="Page title",
                transitionSpec={fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())}) {
                Text(it,style=MaterialTheme.typography.titleLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
        actions()
    }
}
@Composable internal fun LibraryScreen(vm:LibraryModel,openDocument:(Uri)->Unit={},play:(Entry)->Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var settings by rememberSaveable { mutableStateOf(false) }
    var playback by rememberSaveable { mutableStateOf(false) }
    var artwork by rememberSaveable { mutableStateOf(false) }
    var network by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable { mutableStateOf(false) }
    var folderSection by rememberSaveable { mutableStateOf<String?>(null) }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf(ViewFilter.All) }
    val browseState=rememberLazyListState()
    val chipState=rememberScrollState()
    LaunchedEffect(mode,filter){browseState.scrollToItem(0)}
    var keyboard by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Source?>(null) }
    var mark by remember { mutableStateOf<Entry?>(null) }
    val filePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->uri?.let(openDocument)}
    fun openVideo()=filePicker.launch(arrayOf("video/*"))
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if(it!=null)vm.add(it,folderSection?.let(Section::valueOf))
    }
    fun back() {
        when {
            folder -> folder=false
            selection!=null -> selection=null
            settings -> settings=false
            filter!=null -> filter=null
            else -> mode=ViewFilter.All
        }
    }
    BackHandler(mark!=null || folder || selection!=null || settings || filter!=null || mode!=ViewFilter.All){if(mark!=null)mark=null else back()}
    if(playback){PlaybackSettingsPage{playback=false};return}
    if(artwork){ArtworkKeys{artwork=false};return}
    if(network){SourceSettings({network=false}){server,label,section->vm.add(server,label,section);network=false};return}
    if(folder) {
        ChoicePage("Folder contents",listOf("Automatic")+Section.entries.map(Section::name),-1,{folder=false},closeOnPick=true) {
            folderSection=Section.entries.getOrNull(it-1)?.name
            picker.launch(null)
        }
        return
    }
    remove?.let { source ->
        AlertDialog(onDismissRequest={remove=null},title={Text("Remove ${source.label}?")},text={Text("Files and watch history are kept.")},
            confirmButton={TextButton({vm.remove(source);remove=null}){Text("Remove")}},
            dismissButton={TextButton({remove=null}){Text("Cancel")}})
    }
    mark?.let { entry ->
        val watched=state.library.marks[entry.id]?.watched==true
        // An episode names itself: Season 2 has an Episode 1 too.
        ChoicePage(if(entry.episode!=null) "${entry.title}, ${entry.caption}" else entry.title,listOf(if(watched) "Mark unwatched" else "Mark watched"),-1,{mark=null},
            glyphs=listOf(if(watched) Glyph.HISTORY else Glyph.CHECK)) {vm.toggle(entry)}
        return
    }
    val library=state.library
    val items=library.items
    val members=library.titles[selection].orEmpty()
    val groups=remember(library,mode,filter){library.browse(mode,filter)}
    LaunchedEffect(state.initialized,members.isEmpty()){
        if(state.initialized && members.isEmpty())selection=null
    }
    val page=when{settings->"Settings";members.isNotEmpty()->members.first().title;else->"Library"}
    val top=!settings && members.isEmpty()
    val colors=MaterialTheme.colorScheme
    Scaffold(containerColor=if(isSystemInDarkTheme())colors.surfaceContainerLow else colors.surfaceContainer){padding->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal=16.dp)){
            AppHeader(page,if(!top) ::back else null) {
                if(top){
                    if(items.isNotEmpty() || library.sources.isNotEmpty())RoundAction("Open video",Glyph.MOVIE,run=::openVideo)
                    if(library.sources.isNotEmpty())RoundAction("Refresh sources",Glyph.REFRESH,!state.busy){vm.reload(true)}
                    RoundAction("Settings",Glyph.SETTINGS){settings=true;selection=null}
                }
                else if(!settings)members.firstOrNull()?.let { entry ->
                    WatchlistAction(entry,entry.titleId in library.watchlist){vm.setSaved(entry,it)}
                }
            }
            if(top && items.isNotEmpty())DirectorySearch("Search library",filter.orEmpty(),filter!=null,{filter=it},
                onOpen={filter="";keyboard=true},onClose={filter=null},Modifier.padding(bottom=6.dp),
                requestKeyboard=keyboard,onKeyboardRequested={keyboard=false})
            if(top && items.isNotEmpty()){
                Row(Modifier.fillMaxWidth().horizontalScroll(chipState).padding(bottom=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    ViewFilter.entries.forEach { choice -> FamilyChip(choice.name,choice==mode){mode=choice} }
                }
            }
            key(page,settings,selection){
                LazyColumn(Modifier.fillMaxSize().imePadding().semantics { contentDescription="Library contents" },
                    state=if(top)browseState else rememberLazyListState(),contentPadding=PaddingValues(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    if(state.busy)item{ LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=10.dp)) }
                    items(state.issues){Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(vertical=6.dp))}
                    when {
                        settings->{
                            item{FamilyRow(RowPlace.Alone,"Playback",null,leading={AccentDisc(Glyph.PLAY,Accent.DISPLAY)},onClick={playback=true})}
                            item{GroupTitle("Library sources")}
                            itemsIndexed(state.library.sources,key={_,s->s.id}){i,s->
                                FamilyRow(RowPlace(i==0,false),s.label,s.section?.name ?: "Automatic",onClick={remove=s})
                            }
                            item{FamilyRow(RowPlace(state.library.sources.isEmpty(),true),"Add folder",null,leading={AccentDisc(Glyph.FOLDER,Accent.STORAGE)},onClick={folder=true})}
                            item{FamilyRow(RowPlace.Alone,"Add network source","SMB, WebDAV or Jellyfin",leading={AccentDisc(Glyph.WIFI,Accent.CONNECTION)},onClick={network=true})}
                            item{FamilyRow(RowPlace.Alone,"Posters and descriptions",null,leading={AccentDisc(Glyph.PHOTO,Accent.APPS)},onClick={artwork=true})}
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
                                    leading={Symbol(if(watched)Glyph.HISTORY else Glyph.CHECK)},onClick={vm.toggle(start)})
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
                                        leading={Symbol(if(bookmark?.watched==true)Glyph.CHECK else Glyph.PLAY,filled=e==target,
                                            color=if(e==target)colors.primary else colors.onSurfaceVariant)},
                                        trailing={IconButton(onClick={mark=e},modifier=Modifier.semantics{contentDescription="Watch status, ${e.caption.ifBlank{e.title}}"}){Symbol(Glyph.MORE)}},
                                        longClickLabel="Watch status",onLongClick={mark=e},onClick={play(e)})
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
                                    onClick={selection=e.titleId})
                            }
                            if(groups.isEmpty() && !state.busy)item {
                                if(!filter.isNullOrBlank())Text("No matching titles.",Modifier.padding(16.dp))
                                else if(items.isNotEmpty() && mode!=ViewFilter.All)
                                    FamilyRow(RowPlace.Alone,if(mode==ViewFilter.Watchlist)"Star a title to watch later" else "All caught up",
                                        "Show all titles",leading={Symbol(if(mode==ViewFilter.Watchlist)Glyph.STAR else Glyph.CHECK)},onClick={mode=ViewFilter.All})
                                else if(library.sources.isNotEmpty())FamilyRow(RowPlace.Alone,"No videos found","Check your sources in Settings.",onClick={settings=true})
                                else EmptyShelf(::openVideo,{folder=true},{network=true})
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
