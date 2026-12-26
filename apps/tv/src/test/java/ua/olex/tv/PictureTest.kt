@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ua.olex.tv

import androidx.media3.common.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
class PictureTest {
    @Test fun strengthScalesEachUniform(){
        assertTrue(Picture().direct)
        val settings=Look.entries.map { look ->
            val full=Picture(look).settings()
            assertArrayEquals(full.map{it/2}.toFloatArray(),Picture(look,50).settings(),.00001f)
            assertTrue(Picture(look,0).direct)
            full.toList()
        }
        assertEquals(Look.entries.size,settings.distinct().size)
        assertArrayEquals(FloatArray(5),Picture().settings(),0f)
    }
    @Test fun protectHdrAndLowPowerPlayback(){
        val sdr=Format.Builder().setWidth(1920).setHeight(1080).setSampleMimeType(MimeTypes.VIDEO_H265).setFrameRate(23.976f).build()
        assertEquals("1920 × 1080  ·  HEVC  ·  23.976 fps",sdr.streamLabel())
        assertNull(pictureLimit(sdr,false,false,false))
        for(transfer in listOf(C.COLOR_TRANSFER_ST2084,C.COLOR_TRANSFER_HLG)){
            val hdr=sdr.buildUpon().setColorInfo(ColorInfo.Builder().setColorTransfer(transfer).build()).build()
            assertNotNull(pictureLimit(hdr,false,false,false))
            assertTrue(hdr.streamLabel().contains("HDR"))
        }
        assertTrue(sdr.buildUpon().setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION).build().isHdr())
        assertNotNull(pictureLimit(null,false,false,false))
        assertNotNull(pictureLimit(sdr,true,false,false))
        assertNotNull(pictureLimit(sdr,false,true,false))
        assertNotNull(pictureLimit(sdr,false,false,true))
    }
    @Test fun trackNames(){
        assertEquals("Japanese · 5.1",Format.Builder().setLanguage("ja").setLabel("Japanese").setChannelCount(6).build().trackLabel(0))
        assertEquals("Track 3",Format.Builder().setLanguage("und").build().trackLabel(2))
    }
}
