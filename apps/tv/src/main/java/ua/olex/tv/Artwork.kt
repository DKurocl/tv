package ua.olex.tv

import android.content.Context
import android.graphics.BitmapFactory
import android.text.Html
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import ua.olex.tv.ui.*
import java.io.File
import java.util.concurrent.TimeUnit

internal enum class ArtworkProvider{ TMDB, AniList;
    val secret get()="artwork:$name"
}
private data class Candidate(val name:String,val year:Int?,val description:String,val image:String?)
private data class SavedArt(val description:String,val picture:File?)
@Composable internal fun SavedPoster(entry:Entry,modifier:Modifier,fallback:@Composable ()->Unit){
    val context=LocalContext.current.applicationContext
    val bitmap by produceState<android.graphics.Bitmap?>(null,context,entry.series){
        value=withContext(Dispatchers.IO){
            val file=Artwork.poster(context,entry)
            if(!file.isFile)return@withContext null
            val options=BitmapFactory.Options().apply{inJustDecodeBounds=true;inSampleSize=1}
            BitmapFactory.decodeFile(file.path,options)
            options.inJustDecodeBounds=false
            while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize>480)options.inSampleSize*=2
            BitmapFactory.decodeFile(file.path,options)
        }
    }
    val cover=bitmap
    if(cover==null)fallback() else Image(cover.asImageBitmap(),null,modifier,contentScale=ContentScale.Crop)
}
private object Artwork {
    private val client by lazy{OkHttpClient.Builder().callTimeout(12,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()}
    fun poster(ctx:Context,entry:Entry)=File(dir(ctx,entry),"poster")
    private fun dir(ctx:Context,entry:Entry)=File(ctx.filesDir,"artwork/"+hash(entry.series))
    fun saved(ctx:Context,entry:Entry):SavedArt? {
        val dir=dir(ctx,entry)
        val summary=File(dir,"description")
        return if(summary.isFile)SavedArt(summary.readText(),File(dir,"poster").takeIf(File::isFile)) else null
    }
    private fun objectResponse(request:Request):JSONObject=client.newCall(request).execute().use{r->
        check(r.isSuccessful){"Service returned HTTP ${r.code}."}
        val text=r.peekBody(1024L*1024+1).bytes()
        check(text.size<=1024*1024){"Response too large."}
        JSONObject(text.toString(Charsets.UTF_8))
    }
    fun search(ctx:Context,entry:Entry):List<Candidate>{
        val provider=if(entry.section==Section.Anime)ArtworkProvider.AniList else ArtworkProvider.TMDB
        val token=Secrets(ctx).read(provider.secret) ?: error("Add your ${provider.name} access token in Settings.")
        fun authorized(request:Request.Builder)=request.header("Authorization","Bearer $token").build()
        if(provider==ArtworkProvider.AniList){
            val gql="""query MediaSearch(${'$'}name:String!) { Page(perPage:8) { media(search:${'$'}name,type:ANIME) { title { english romaji native } seasonYear description(asHtml:false) coverImage { medium } } } }"""
            val body=JSONObject().put("query",gql).put("variables",JSONObject().put("name",entry.title))
            val reply=objectResponse(authorized(Request.Builder().url("https://graphql.anilist.co")
                .post(body.toString().toRequestBody("application/json".toMediaType()))))
            val matches=reply.getJSONObject("data").getJSONObject("Page").getJSONArray("media")
            return (0 until matches.length()).map{i->
                val m=matches.getJSONObject(i)
                val title=m.optJSONObject("title")
                val description=Html.fromHtml(m.nonEmpty("description").orEmpty(),Html.FROM_HTML_MODE_COMPACT).toString()
                Candidate(title?.nonEmpty("english") ?: title?.nonEmpty("romaji") ?: title?.nonEmpty("native") ?: entry.title,
                    m.optInt("seasonYear").takeIf{it>0},description,m.optJSONObject("coverImage")?.nonEmpty("medium"))
            }
        }
        val movie=entry.section==Section.Movies
        val url="https://api.themoviedb.org/3/search/${if(movie) "movie" else "tv"}".toHttpUrl().newBuilder()
            .addQueryParameter("query",entry.title).addQueryParameter("include_adult","false")
        entry.year?.let{url.addQueryParameter(if(movie) "primary_release_year" else "first_air_date_year",it.toString())}
        val matches=objectResponse(authorized(Request.Builder().url(url.build()))).getJSONArray("results")
        return (0 until minOf(8,matches.length())).map{i->
            val m=matches.getJSONObject(i)
            Candidate(m.nonEmpty(if(movie) "title" else "name") ?: entry.title,
                m.nonEmpty(if(movie) "release_date" else "first_air_date")?.take(4)?.toIntOrNull(),
                m.nonEmpty("overview").orEmpty(),m.nonEmpty("poster_path")?.takeIf{it.startsWith('/')}?.let{"https://image.tmdb.org/t/p/w185$it"})
        }
    }
    fun save(ctx:Context,entry:Entry,candidate:Candidate):SavedArt{
        val dir=dir(ctx,entry).apply{mkdirs()}
        candidate.image?.let{link->
            val url=link.toHttpUrl()
            require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
                (url.host=="image.tmdb.org" || url.host.endsWith(".anilist.co"))){"Unexpected image address."}
            client.newCall(Request.Builder().url(url).build()).execute().use{r->
                check(r.isSuccessful){"Poster unavailable."}
                val bytes=r.peekBody(2L*1024*1024+1).bytes()
                check(bytes.size<=2*1024*1024){"Poster too large."}
                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                check(bounds.outWidth in 1..1200 && bounds.outHeight in 1..1200){"Invalid poster."}
                write(dir,"poster",bytes)
            }
        }
        if(candidate.image==null)File(dir,"poster").delete()
        write(dir,"description",candidate.description.toByteArray())
        return requireNotNull(saved(ctx,entry))
    }
    fun remove(ctx:Context,entry:Entry){dir(ctx,entry).deleteRecursively()}
    private fun write(dir:File,name:String,bytes:ByteArray){
        val f=File.createTempFile("writing",".tmp",dir)
        try{f.writeBytes(bytes);check(f.renameTo(File(dir,name)))}finally{f.delete()}
    }
    private fun JSONObject.nonEmpty(key:String)=optString(key).takeUnless{it.isEmpty() || it=="null"}
}

@Composable internal fun ArtworkKeys(close:()->Unit){
    val ctx=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var note by remember{mutableStateOf<String?>(null)}
    BackHandler(onBack=close)
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.surfaceContainer){
        Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal=16.dp)){
            AppHeader("Posters and descriptions",close)
            ArtworkProvider.entries.forEach{provider->key(provider){
                var token by remember{mutableStateOf("")}
                // The field never shows a stored token, so say whether there is one; null until read.
                var saved by remember{mutableStateOf<Boolean?>(null)}
                LaunchedEffect(provider){saved=withContext(Dispatchers.IO){Secrets(ctx).has(provider.secret)}}
                GroupTitle(provider.name)
                OutlinedTextField(token,{token=it},Modifier.fillMaxWidth(),label={Text("Access token")},visualTransformation=PasswordVisualTransformation(),singleLine=true,
                    supportingText=saved?.let{{Text(if(it) "Saved. A new token replaces it." else "Not saved")}})
                Row{
                    TextButton(onClick={
                        val value=token.trim()
                        scope.launch{
                            try{withContext(Dispatchers.IO){Secrets(ctx).write(provider.secret,value)};token="";saved=true;note="${provider.name} token saved."}
                            catch(e:CancellationException){throw e}
                            catch(_:Exception){note="Could not save the token."}
                        }
                    },enabled=token.isNotBlank()){Text("Save")}
                    TextButton(onClick={
                        scope.launch{withContext(Dispatchers.IO){Secrets(ctx).clear(provider.secret)};token="";saved=false;note="${provider.name} token removed."}
                    },enabled=saved==true){Text("Remove token")}
                }
            }}
            note?.let{Text(it,Modifier.padding(vertical=8.dp))}
            Text("This product uses the TMDB API but is not endorsed or certified by TMDB.",style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable internal fun ArtworkDetails(entry:Entry){
    val ctx=LocalContext.current.applicationContext
    if(LocalPowerSave.current)return
    var options by remember(entry.series){mutableStateOf<List<Candidate>?>(null)}
    var selected by remember(entry.series){mutableStateOf<Candidate?>(null)}
    var action by remember(entry.series){mutableStateOf<String?>(null)}
    var details by remember(entry.series){mutableStateOf<SavedArt?>(null)}
    var note by remember(entry.series){mutableStateOf<String?>(null)}
    LaunchedEffect(entry.series,action){
        try{
            when(action){
                "search"->{options=withContext(Dispatchers.IO){Artwork.search(ctx,entry)};if(options.isNullOrEmpty())note="No matching titles."}
                "save"->{val candidate=selected ?: return@LaunchedEffect;details=withContext(Dispatchers.IO){Artwork.save(ctx,entry,candidate)};options=null}
                "remove"->{withContext(Dispatchers.IO){Artwork.remove(ctx,entry)};details=null}
                else->details=withContext(Dispatchers.IO){Artwork.saved(ctx,entry)}
            }
            action=null
        }catch(e:CancellationException){throw e}
        catch(e:Exception){note=e.localizedMessage ?: "Metadata unavailable.";action=null}
    }
    val file=details?.picture
    val poster by produceState<android.graphics.Bitmap?>(null,file){
        value=if(file!=null)withContext(Dispatchers.IO){BitmapFactory.decodeFile(file.path)} else null
    }
    Column(Modifier.padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
        val saved=details
        if(saved!=null){
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                poster?.let{Image(it.asImageBitmap(),null,Modifier.size(86.dp,128.dp),contentScale=ContentScale.Crop)}
                if(saved.description.isNotBlank())Text(saved.description,style=MaterialTheme.typography.bodyMedium)
            }
            TextButton(onClick={note=null;action="remove"},enabled=action==null){Text("Remove details")}
        }else{
            TextButton(onClick={note=null;action="search"},enabled=action==null){
                Text(if(action==null) "Find poster and description" else "Loading details")
            }
            options?.forEachIndexed{i,match->
                FamilyRow(RowPlace(i==0,i==options!!.lastIndex),match.name,match.year?.toString(),enabled=action==null,
                    onClick={selected=match;action="save"})
            }
        }
        note?.let{Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
    }
}
