package ua.olex.tv

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.util.Xml
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.fileinformation.FileStandardInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.auth.NtlmAuthenticator
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.Closeable
import okhttp3.Response
import java.net.URI
import java.util.concurrent.TimeUnit

enum class Protocol { SMB, WebDAV, Jellyfin }
data class Server(val protocol:Protocol,val address:String,val user:String,val credential:String) {
    val uri get()=URI(address)
    val parts get()=uri.path.orEmpty().split('/').filter(String::isNotEmpty)
    fun validate(){
        val u=uri
        require(u.host!=null && u.userInfo==null && u.query==null && u.fragment==null) {"Enter a server address without credentials or a query."}
        require(parts.none{it=="." || it==".." || '\\' in it}){"The server path is invalid."}
        if(protocol==Protocol.SMB)require(u.scheme=="smb" && parts.isNotEmpty()){"Enter smb://host/share or a folder in that share."}
        else require(u.scheme=="https"){"Enter an HTTPS server address."}
        if(protocol==Protocol.Jellyfin)require(credential.isNotBlank()){"Enter your Jellyfin API key."}
    }
    fun encode()=JSONObject().put("protocol",protocol.name).put("address",address).put("user",user).put("credential",credential).toString()
    fun base()=(address.trimEnd('/')+"/").toHttpUrl()
    companion object {
        fun decode(encoded:String)=JSONObject(encoded).run{Server(Protocol.valueOf(getString("protocol")),getString("address"),getString("user"),getString("credential")).also{it.validate()}}
    }
}
internal const val MEDIA_AUTHORITY="ua.olex.tv.media"
internal const val NETWORK_ID="server:"
private val sourceClient=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).build()
private fun HttpUrl.within(base:HttpUrl)=scheme==base.scheme && host==base.host && port==base.port &&
    encodedPath.startsWith(base.encodedPath) && username.isEmpty() && password.isEmpty()
private fun Server.request(url:HttpUrl):Request.Builder {
    require(url.within(base())){"The server returned a location outside this source."}
    return Request.Builder().url(url).apply{
        if(protocol==Protocol.Jellyfin)header("X-Emby-Token",credential)
        else if(user.isNotBlank())header("Authorization",Credentials.basic(user,credential,Charsets.UTF_8))
    }
}
private class Smb(server:Server):Closeable {
    private val client=SMBClient(SmbConfig.builder().withTimeout(12,TimeUnit.SECONDS)
        .withSoTimeout(15,TimeUnit.SECONDS).withSigningRequired(true).withAuthenticators(NtlmAuthenticator.Factory()).build())
    val share:DiskShare
    init{
        try {
            val domain=server.user.substringBefore('\\',"")
            val user=server.user.substringAfter('\\')
            val auth=if(user.isBlank())AuthenticationContext.anonymous() else AuthenticationContext(user,server.credential.toCharArray(),domain)
            val connection=client.connect(server.uri.host,server.uri.port.takeIf{it>0} ?: 445)
            share=connection.authenticate(auth).connectShare(server.parts.first()) as DiskShare
        }catch(e:Exception){client.close();throw e}
    }
    override fun close()=client.close()
}
internal suspend fun scanNetwork(ctx:Context,source:Source,server:Server,client:OkHttpClient=sourceClient):List<Entry> {
    val power=ctx.getSystemService(PowerManager::class.java)
    suspend fun active(){
        currentCoroutineContext().ensureActive()
        check(power.currentThermalStatus<PowerManager.THERMAL_STATUS_SEVERE) {"Scan paused while the phone cools down."}
    }
    val items=mutableListOf<Entry>()
    fun add(locator:String,path:String){
        val name=path.substringAfterLast('/')
        if(Names.video(name)){
            val uri=Uri.Builder().scheme("content").authority(MEDIA_AUTHORITY).appendPath(source.id).appendPath(locator).appendPath(name).build()
            items+=Names.parse(uri.toString(),source,path)
        }
    }
    when(server.protocol){
        Protocol.SMB->Smb(server).use{smb->
            val queue=ArrayDeque<String>()
            queue.add(server.parts.drop(1).joinToString("\\"))
            while(queue.isNotEmpty()){
                active()
                val folder=queue.removeFirst()
                for(item in smb.share.list(folder)){
                    val name=item.fileName
                    if(name=="." || name==".." || '/' in name || '\\' in name || item.fileAttributes and 0x400L!=0L)continue
                    val path=if(folder.isBlank())name else "$folder\\$name"
                    if(item.fileAttributes and 0x10L!=0L)queue.add(path)
                    else add(path,"${source.label}/${path.replace('\\','/')}")
                }
            }
        }
        Protocol.WebDAV->{
            val base=server.base()
            val queue=ArrayDeque<HttpUrl>()
            val seen=mutableSetOf<HttpUrl>()
            queue.add(base)
            while(queue.isNotEmpty()){
                active()
                val folder=queue.removeFirst()
                if(!seen.add(folder))continue
                val body="""<propfind xmlns="DAV:"><prop><resourcetype/></prop></propfind>""".toRequestBody("application/xml".toMediaType())
                val request=server.request(folder).header("Depth","1").method("PROPFIND",body).build()
                client.newCall(request).execute().use{response->
                    check(response.code==207){"WebDAV returned HTTP ${response.code}."}
                    val parser=Xml.newPullParser().apply {
                        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true)
                        setInput(requireNotNull(response.body).byteStream(),null)
                    }
                    var href:String?=null
                    var dir=false
                    while(parser.eventType!=XmlPullParser.END_DOCUMENT){
                        if(parser.eventType==XmlPullParser.START_TAG && parser.namespace=="DAV:"){
                            when(parser.name){
                                "response"->{href=null;dir=false}
                                "href"->href=parser.nextText()
                                "collection"->dir=true
                            }
                        }else if(parser.eventType==XmlPullParser.END_TAG && parser.namespace=="DAV:" && parser.name=="response"){
                            val url=href?.let(folder::resolve)?.takeIf{it.within(base) && it.query==null && it.fragment==null}
                            if(url!=null){
                                if(dir)queue.add((url.toString().trimEnd('/')+"/").toHttpUrl())
                                else add(url.toString(),url.pathSegments.joinToString("/"))
                            }
                        }
                        parser.next()
                    }
                }
            }
        }
        Protocol.Jellyfin->{
            val base=server.base()
            var start=0
            do{
                active()
                val url=base.newBuilder().addPathSegment("Items").addQueryParameter("Recursive","true")
                    .addQueryParameter("IncludeItemTypes","Movie,Episode,Video").addQueryParameter("Fields","Path,MediaSources")
                    .addQueryParameter("StartIndex",start.toString()).addQueryParameter("Limit","100").build()
                val json=client.newCall(server.request(url).build()).execute().use{response->
                    check(response.isSuccessful){"Jellyfin returned HTTP ${response.code}."}
                    JSONObject(requireNotNull(response.body).string())
                }
                val entries=json.getJSONArray("Items")
                for(i in 0 until entries.length()){
                    val item=entries.getJSONObject(i)
                    val media=item.optJSONArray("MediaSources")?.optJSONObject(0)
                    val path=media?.optString("Path")?.takeIf{it.isNotBlank() && it!="null"} ?: item.optString("Path")
                    val url=base.newBuilder().addPathSegment("Videos").addPathSegment(item.getString("Id")).addPathSegment("stream")
                        .addQueryParameter("static","true")
                    media?.optString("Id")?.takeIf{it.isNotBlank()}?.let{url.addQueryParameter("MediaSourceId",it)}
                    add(url.build().toString(),path.replace('\\','/'))
                }
                start+=entries.length()
            }while(entries.length()>0 && start<json.optInt("TotalRecordCount",Int.MAX_VALUE))
        }
    }
    return items.distinctBy(Entry::id)
}
internal interface SeekableMedia:Closeable{
    val length:Long
    fun read(offset:Long,size:Int,output:ByteArray):Int
}
internal fun openNetwork(server:Server,locator:String,client:OkHttpClient=sourceClient):SeekableMedia {
    if(server.protocol==Protocol.SMB){
        require(locator.split('\\').all{it.isNotBlank() && it!="." && it!=".." && '/' !in it})
        val smb=Smb(server)
        try{
            val file=smb.share.openFile(locator,setOf(AccessMask.GENERIC_READ),null,SMB2ShareAccess.ALL,SMB2CreateDisposition.FILE_OPEN,null)
            val size=file.getFileInformation(FileStandardInformation::class.java).endOfFile
            return object:SeekableMedia{
                override val length=size
                override fun read(offset:Long,size:Int,output:ByteArray)=file.read(output,offset,0,size).coerceAtLeast(0)
                override fun close(){try{file.close()}finally{smb.close()}}
            }
        }catch(e:Exception){smb.close();throw e}
    }
    val url=locator.toHttpUrl()
    fun fetch(start:Long,end:Long)=client.newCall(server.request(url).header("Range","bytes=$start-$end")
        .header("Accept-Encoding","identity").build()).execute()
    val size=fetch(0,0).use{response->
        val range=response.header("Content-Range").orEmpty()
        check(response.code==206 && range.startsWith("bytes 0-0/")){"This server does not support seekable playback."}
        range.substringAfter('/').toLongOrNull()?.takeIf{it>0} ?: error("The server did not report a valid video size.")
    }
    return object:SeekableMedia{
        override val length=size
        private var response:Response?=null
        private var cursor=0L
        private var end=-1L
        override fun read(offset:Long,size:Int,output:ByteArray):Int{
            require(offset>=0 && size in 0..output.size)
            if(offset>=length || size==0)return 0
            // Keep sequential reads on the same connection. A seek discards only the unread tail.
            if(response==null || offset!=cursor){
                close()
                end=offset+minOf(length-offset,8L*1024*1024)-1
                val r=fetch(offset,end)
                if(r.code!=206 || r.header("Content-Range")!="bytes $offset-$end/$length"){
                    r.close()
                    throw java.io.IOException("The server returned an unexpected byte range.")
                }
                response=r
                cursor=offset
            }
            val count=minOf(size,(end-offset+1).toInt())
            try{
                val stream=requireNotNull(response?.body).source()
                var copied=0
                while(copied<count){
                    val n=stream.read(output,copied,count-copied)
                    if(n<0)throw java.io.EOFException("Incomplete video range")
                    copied+=n
                }
                cursor+=count
                if(cursor>end)close()
                return count
            }catch(e:java.io.IOException){
                close()
                throw e
            }
        }
        override fun close(){response?.close();response=null}
    }
}
