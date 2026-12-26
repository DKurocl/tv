package ua.olex.tv

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
class NetworkSourceTest {
    private fun localServer(test:(MockWebServer,OkHttpClient)->Unit){
        val loopback=java.net.InetAddress.getLoopbackAddress()
        val identity=HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName(requireNotNull(loopback.hostAddress)).build()
        val serverTls=HandshakeCertificates.Builder().heldCertificate(identity).build()
        val trust=HandshakeCertificates.Builder().addTrustedCertificate(identity.certificate).build()
        MockWebServer().use { server->
            server.useHttps(serverTls.sslSocketFactory(),false)
            val transport=OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(),trust.trustManager)
                .followRedirects(false).followSslRedirects(false).build()
            server.start(loopback,0)
            try{test(server,transport)}finally{transport.connectionPool.evictAll();transport.dispatcher.executorService.shutdown()}
        }
    }

    @Test fun webdavListsOnlyTheSelectedSourceAndStreamsSeekableBytes()=localServer { server,transport->
        val marker="content"
        fun props(vararg values:Pair<String,Boolean>):String=values.joinToString("",prefix="""<multistatus xmlns="DAV:">""",postfix="</multistatus>"){(path,dir)->
            "<response><href>$path</href><propstat><prop><resourcetype>${if(dir) "<collection/>" else ""}</resourcetype></prop><status>HTTP/1.1 200 OK</status></propstat></response>"
        }
        val source=Source("server:test","Library",Section.Shows)
        server.dispatcher=object:Dispatcher(){
            override fun dispatch(request:RecordedRequest):MockResponse=when(request.method to request.path){
                "PROPFIND" to "/dav/"->MockResponse().setResponseCode(207).setBody(props("/dav/" to true,"/dav/Shows/" to true,"/other/surprise.mkv" to false))
                "PROPFIND" to "/dav/Shows/"->MockResponse().setResponseCode(207).setBody(props("/dav/Shows/" to true,"/dav/Shows/Pluto.S01E02.mkv" to false))
                "GET" to "/dav/Shows/Pluto.S01E02.mkv"->{
                    val range=request.getHeader("Range")?.removePrefix("bytes=")?.split('-').orEmpty()
                    if(range.size!=2)MockResponse().setResponseCode(400) else{
                        val a=range[0].toInt()
                        val b=range[1].toInt()
                        MockResponse().setResponseCode(206).setHeader("Content-Range","bytes $a-$b/${marker.length}")
                            .setBody(marker.substring(a,b+1))
                    }
                }
                else->MockResponse().setResponseCode(404)
            }
        }
        val cfg=Server(Protocol.WebDAV,server.url("/dav/").toString(),"owner","demo")
        val app=RuntimeEnvironment.getApplication()
        val found=runBlocking{scanNetwork(app,source,cfg,transport)}
        assertEquals(listOf("Pluto"),found.map(Entry::title))
        assertEquals(2,found.single().episode)
        openNetwork(cfg,server.url("/dav/Shows/Pluto.S01E02.mkv").toString(),transport).use { file->
            assertEquals(7L,file.length)
            val data=ByteArray(4)
            assertEquals(4,file.read(2,4,data))
            assertEquals("nten",data.toString(Charsets.UTF_8))
            assertEquals(1,file.read(6,4,data))
            assertEquals(0,file.read(7,4,data))
            assertEquals(4,server.requestCount)
            assertEquals(3,file.read(0,3,data))
            assertEquals("con",data.decodeToString(0,3))
            assertEquals(2,file.read(4,2,data))
            assertEquals("en",data.decodeToString(0,2))
            assertEquals(6,server.requestCount)
        }
        assertThrows(IllegalArgumentException::class.java){
            openNetwork(cfg,server.url("/neighbor/clip.mkv").toString(),transport)
        }
    }
    @Test fun jellyfinUsesItemsAndDirectStreamWithTheOwnersKey()=localServer{server,transport->
        server.enqueue(MockResponse().setBody("""{"Items":[{"Id":"episode","Path":"/library/Series/Series.S02E04.mkv","MediaSources":[{"Id":"source","Path":"/library/Series/Series.S02E04.mkv"}]}],"TotalRecordCount":1}"""))
        val app=RuntimeEnvironment.getApplication()
        val cfg=Server(Protocol.Jellyfin,server.url("/jellyfin/").toString(),"","owner-token")
        val found=runBlocking{scanNetwork(app,Source("server:jellyfin","TV",null),cfg,transport)}
        val info=server.takeRequest()
        assertEquals("/jellyfin/Items",info.requestUrl?.encodedPath)
        assertEquals("owner-token",info.getHeader("X-Emby-Token"))
        assertFalse(info.path.orEmpty().contains("owner-token"))
        assertEquals(4,found.single().episode)
        val locator=android.net.Uri.parse(found.single().id).pathSegments[1]
        assertTrue(locator.endsWith("/jellyfin/Videos/episode/stream?static=true&MediaSourceId=source"))
    }
}
