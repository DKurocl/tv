package ua.olex.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.roundToInt

internal object HardwareFrame {
    private const val TARGET_EDGE = 224
    private const val DECODE_LIMIT_MS = 2500L
    private const val POLL_US = 5_000L

    fun read(context: Context, uri: Uri, timeMs: Long, allowed: () -> Boolean): Bitmap? {
        if (!allowed()) return null
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            val transfer=intValue(format,MediaFormat.KEY_COLOR_TRANSFER,MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            if(transfer==MediaFormat.COLOR_TRANSFER_ST2084 || transfer==MediaFormat.COLOR_TRANSFER_HLG)return null
            val pixels=intValue(format,MediaFormat.KEY_WIDTH,0).toLong()*intValue(format,MediaFormat.KEY_HEIGHT,0)
            if(pixels>1920L*1080 || !allowed())return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(track)
            extractor.seekTo(timeMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            if (extractor.sampleTime < 0 || extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) return null
            val requestedColor = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
                if (info.isEncoder || !info.isHardwareAccelerated || info.isSoftwareOnly) return@firstOrNull false
                val capabilities = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: return@firstOrNull false
                requestedColor in capabilities.colorFormats && capabilities.isFormatSupported(format)
            } ?: return null
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, requestedColor)
            val codec = MediaCodec.createByCodecName(decoder.name)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val frame = decode(extractor, codec, allowed) ?: return null
                val rotation = intValue(format, MediaFormat.KEY_ROTATION, 0)
                if (rotation == 0) return frame
                return Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply {
                    setRotate(rotation.toFloat())
                }, false).also { if (it !== frame) frame.recycle() }
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun decode(extractor: MediaExtractor, codec: MediaCodec, allowed: () -> Boolean): Bitmap? {
        val until = SystemClock.elapsedRealtime() + DECODE_LIMIT_MS
        val buffer = MediaCodec.BufferInfo()
        var inputEnded = false
        while (allowed() && SystemClock.elapsedRealtime() < until) {
            if (!inputEnded) {
                val input = codec.dequeueInputBuffer(POLL_US)
                if (input >= 0) {
                    val data = codec.getInputBuffer(input) ?: return null
                    data.clear()
                    val time = extractor.sampleTime
                    if (time >= 0 && extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0) return null
                    val size = if (time < 0) -1 else extractor.readSampleData(data, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        codec.queueInputBuffer(input, 0, size, time, 0)
                        extractor.advance()
                    }
                }
            }
            val output = codec.dequeueOutputBuffer(buffer, POLL_US)
            if (output < 0) continue
            try {
                if (buffer.size > 0 && allowed()) {
                    codec.getOutputImage(output)?.use { image ->
                        return copyPreview(image, codec.outputFormat)
                    }
                }
                if (buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return null
            } finally {
                codec.releaseOutputBuffer(output, false)
            }
        }
        return null
    }

    private fun copyPreview(image: Image, format: MediaFormat): Bitmap? {
        if (image.format != ImageFormat.YUV_420_888) return null
        val transfer = intValue(format, MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        if (transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG) return null
        val crop = image.cropRect
        val ratio = minOf(1.0, TARGET_EDGE.toDouble() / max(crop.width(), crop.height()))
        val width = (ratio * crop.width()).roundToInt()
        val height = (ratio * crop.height()).roundToInt()
        if (width < 1 || height < 1) return null
        val range = intValue(format, MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        val full = range == MediaFormat.COLOR_RANGE_FULL
        val standard = intValue(format, MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        val bt709 = standard == MediaFormat.COLOR_STANDARD_BT709
        val rScale = if (bt709) 1.5748f else 1.402f
        val bScale = if (bt709) 1.8556f else 1.772f
        val gCb = if (bt709) .1873f else .3441f
        val gCr = if (bt709) .4681f else .7141f
        val chromaScale = if (full) 1f else 255f / 224f
        val yPlane = PlaneReader(image.planes[0])
        val cbPlane = PlaneReader(image.planes[1])
        val crPlane = PlaneReader(image.planes[2])
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = crop.top + y * crop.height() / height
            for (x in 0 until width) {
                val column = crop.left + x * crop.width() / width
                val luma = yPlane.sample(column, row)
                val l = if (full) luma.toFloat() else (luma - 16) * (255f / 219f)
                val cb = (cbPlane.sample(column / 2, row / 2) - 128) * chromaScale
                val cr = (crPlane.sample(column / 2, row / 2) - 128) * chromaScale
                val r = (l + rScale * cr).roundToInt().coerceIn(0, 255)
                val g = (l - gCb * cb - gCr * cr).roundToInt().coerceIn(0, 255)
                val b = (l + bScale * cb).roundToInt().coerceIn(0, 255)
                pixels[y * width + x] = 0xff000000.toInt() or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private class PlaneReader(plane: Image.Plane) {
        private val pixels = plane.buffer
        private val start = pixels.position()
        private val rowStride = plane.rowStride
        private val pixelStride = plane.pixelStride

        fun sample(x: Int, y: Int): Int =
            pixels.get(start + y * rowStride + x * pixelStride).toInt() and 0xff
    }

    private fun intValue(format: MediaFormat, key: String, default: Int): Int =
        if (format.containsKey(key)) format.getInteger(key) else default
}
