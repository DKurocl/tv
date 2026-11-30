@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package ua.olex.tv

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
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
        setContent { AppTheme { PowerAware { LibraryScreen(model,::play) } } }
        if(savedInstanceState==null) handle(intent)
    }
    override fun onStart(){super.onStart();model.reload(true)}
    override fun onStop(){model.pauseScanning();super.onStop()}
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);setIntent(intent);handle(intent)}
    private fun handle(intent:Intent){
        if(intent.action==RESUME) {
            startActivity(Intent(this,PlayerActivity::class.java).setAction(RESUME))
            return
        }
        val uri=when(intent.action){
            Intent.ACTION_VIEW->intent.data
            Intent.ACTION_SEND->intent.getParcelableExtra(Intent.EXTRA_STREAM,Uri::class.java)
            else->null
        } ?: return
        if(uri.scheme!="content" || uri.authority==packageName+".media")return
        if(intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION!=0)
            runCatching { contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        startActivity(Intent(this,PlayerActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    private fun play(entry:Entry){
        startActivity(Intent(this,PlayerActivity::class.java).setData(Uri.parse(entry.id)))
    }
    companion object { const val RESUME="ua.olex.tv.RESUME" }
}

@Composable internal fun RoundAction(label:String,glyph:Glyph,enabled:Boolean=true,run:()->Unit) {
    FilledTonalIconButton(onClick=run,enabled=enabled,shapes=IconButtonDefaults.shapes(),
        modifier=Modifier.size(48.dp).semantics { contentDescription=label }) { Symbol(glyph) }
}
@Composable internal fun AppHeader(title:String,back:(()->Unit)?=null,actions:@Composable RowScope.()->Unit={}) {
    Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        if(back!=null)RoundAction("Back",Glyph.BACK,run=back)
        Text(title,Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
        actions()
    }
}
private val destinations=listOf("Home" to Glyph.HOME,"Movies" to Glyph.VIDEO,"Shows" to Glyph.LIBRARY,"Anime" to Glyph.STAR)
@Composable internal fun LibraryScreen(vm:LibraryModel,play:(Entry)->Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var artwork by rememberSaveable { mutableStateOf(false) }
    var network by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable { mutableStateOf(false) }
    var folderSection by rememberSaveable { mutableStateOf<String?>(null) }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by remember { mutableStateOf<Source?>(null) }
    var mark by remember { mutableStateOf<Entry?>(null) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if(it!=null)vm.add(it,folderSection?.let(Section::valueOf))
    }
    fun back() {
        when {
            folder -> folder=false
            selection!=null -> selection=null
            settings -> settings=false
            filter!=null -> filter=null
            else -> tab=0
        }
    }
    BackHandler(folder || selection!=null || settings || tab!=0 || filter!=null){back()}
    if(artwork){ArtworkKeys{artwork=false};return}
    if(network){SourceSettings({network=false}){server,label,section->vm.add(server,label,section);network=false};return}
    if(folder) {
        ChoicePage("Folder contents",listOf("Automatic")+Section.entries.map(Section::name),-1,{folder=false}) {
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
        ChoicePage(entry.title,listOf(if(watched) "Mark unwatched" else "Mark watched"),-1,{mark=null}) {vm.toggle(entry)}
        return
    }
    val items=state.library.items
    val members=remember(items,selection){items.filter { it.id==selection || it.series==selection }}
    val groups=remember(items,tab,filter) {
        items.filter { (tab==0 || it.section==Section.entries[tab-1]) && (filter.isNullOrBlank() || it.title.contains(filter.orEmpty(),true)) }
            .groupBy { if(it.section==Section.Movies) it.id else it.series }.values.toList()
    }
    val page=when{settings->"Settings";members.isNotEmpty()->members.first().title;else->destinations[tab].first}
    val top=!settings && members.isEmpty()
    Scaffold(containerColor=MaterialTheme.colorScheme.surfaceContainer,bottomBar={
        if(top)NavigationBar { destinations.forEachIndexed { i,(label,icon) ->
            NavigationBarItem(tab==i,{tab=i;filter=null},{Symbol(icon,filled=tab==i)},label={Text(label)})
        } }
    }){padding->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal=16.dp)){
            AppHeader(page,if(!top) ::back else null) {
                if(top && items.isNotEmpty())RoundAction("Search library",Glyph.SEARCH){filter=if(filter==null) "" else null}
                if(tab==0 && top)RoundAction("Settings",Glyph.SETTINGS){settings=true;selection=null}
            }
            if(filter!=null && top)OutlinedTextField(filter.orEmpty(),{filter=it},Modifier.fillMaxWidth().padding(bottom=8.dp),label={Text("Search library")},singleLine=true)
            key(page,settings,selection,tab){
                LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    if(state.busy)item{ LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=10.dp)) }
                    items(state.issues){Text(it,color=MaterialTheme.colorScheme.error,modifier=Modifier.padding(vertical=6.dp))}
                    when {
                        settings->{
                            item{GroupTitle("Library sources")}
                            itemsIndexed(state.library.sources,key={_,s->s.id}){i,s->
                                FamilyRow(RowPlace(i==0,false),s.label,s.section?.name ?: "Automatic",onClick={remove=s})
                            }
                            item{FamilyRow(RowPlace(state.library.sources.isEmpty(),true),"Add folder",null,leading={AccentDisc(Glyph.FOLDER,Accent.STORAGE)},onClick={folder=true})}
                            item{FamilyRow(RowPlace.Alone,"Add network source","SMB, WebDAV or Jellyfin",leading={AccentDisc(Glyph.WIFI,Accent.CONNECTION)},onClick={network=true})}
                            item{FamilyRow(RowPlace.Alone,"Posters and descriptions",null,onClick={artwork=true})}
                            item{FamilyRow(RowPlace.Alone,"Refresh library",null,onClick={vm.reload(true)})}
                        }
                        members.isNotEmpty()->{
                            item{ArtworkDetails(members.first())}
                            members.groupBy(Entry::season).forEach{(season,entries)->
                                if(season!=null)item{GroupTitle(if(season==0) "Specials" else "Season $season")}
                                itemsIndexed(entries,key={_,e->e.id}){i,e->
                                    val watched=state.library.marks[e.id]?.watched==true
                                    val title=e.episode?.let{"Episode $it"} ?: e.title
                                    FamilyRow(RowPlace(i==0,i==entries.lastIndex),title,listOf(e.caption,if(watched) "Watched" else "").filter(String::isNotEmpty).joinToString(" · ").ifBlank{null},
                                        trailing={RoundAction("Watch status",if(watched) Glyph.CHECK else Glyph.MORE){mark=e}},onClick={play(e)})
                                }
                            }
                        }
                        else->{
                            val resume=if(tab==0 && filter==null) state.library.resume.take(5) else emptyList()
                            if(resume.isNotEmpty())item{GroupTitle("Continue watching")}
                            itemsIndexed(resume,key={_,e->"resume:"+e.id}){i,e->
                                FamilyRow(RowPlace(i==0,i==resume.lastIndex),e.title,e.caption.ifBlank{null},leading={Symbol(Glyph.PLAY)},onClick={play(e)})
                            }
                            if(groups.isNotEmpty())item{GroupTitle(if(tab==0) "Library" else destinations[tab].first)}
                            itemsIndexed(groups,key={_,g->g.first().id}){i,g->
                                val e=g.first()
                                FamilyRow(RowPlace(i==0,i==groups.lastIndex),e.title,if(e.section==Section.Movies) e.year?.toString() else "${g.size} episodes",
                                    leading={LocalFrame(e.id,1000,Modifier.size(60.dp,42.dp))},onClick={selection=if(e.section==Section.Movies) e.id else e.series})
                            }
                            if(groups.isEmpty() && !state.busy)item {
                                if(!filter.isNullOrBlank())Text("No matching titles.",Modifier.padding(16.dp))
                                else FamilyRow(RowPlace.Alone,"Add your videos","Choose a folder to scan.",leading={AccentDisc(Glyph.FOLDER,Accent.STORAGE)},onClick={folder=true})
                            }
                        }
                    }
                }
            }
        }
    }
}
