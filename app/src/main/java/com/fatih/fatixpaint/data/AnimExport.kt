package com.fatih.fatixpaint.data

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.Image
import kotlinx.coroutines.CancellationException
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/** Animated GIF writer (own LZW encoder, adaptive 255-colour palette + 1 transparent index). */
object GifExporter {

    fun export(
        file: File, w: Int, h: Int, transparent: Boolean, delaysCs: IntArray,
        render: (Int) -> Bitmap, onProgress: (Float) -> Unit, cancelled: () -> Boolean
    ) {
        val n = delaysCs.size
        val px = IntArray(w * h)
        val hist = IntArray(32768)
        for (i in 0 until n) {
            if (cancelled()) throw CancellationException("cancelled")
            val b = render(i)
            b.getPixels(px, 0, w, 0, 0, w, h)
            b.recycle()
            var k = 0
            while (k < px.size) {
                val c = px[k]
                if ((c ushr 24) >= 128) {
                    val key = (((c shr 19) and 31) shl 10) or (((c shr 11) and 31) shl 5) or ((c shr 3) and 31)
                    hist[key]++
                }
                k += 3
            }
            onProgress(0.3f * (i + 1) / n)
        }
        val keys = hist.indices.filter { hist[it] > 0 }.sortedByDescending { hist[it] }.take(255)
        val pr = IntArray(256); val pg = IntArray(256); val pb = IntArray(256)
        var count = keys.size
        keys.forEachIndexed { i, key ->
            pr[i] = ((key shr 10) and 31) * 255 / 31
            pg[i] = ((key shr 5) and 31) * 255 / 31
            pb[i] = (key and 31) * 255 / 31
        }
        if (count == 0) count = 1
        val cache = IntArray(32768) { -1 }
        val transIdx = 255

        BufferedOutputStream(file.outputStream()).use { out ->
            out.write("GIF89a".toByteArray())
            writeShort(out, w); writeShort(out, h)
            out.write(0xF7); out.write(0); out.write(0)
            for (i in 0 until 256) { out.write(pr[i]); out.write(pg[i]); out.write(pb[i]) }
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
            out.write("NETSCAPE2.0".toByteArray())
            out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
            val idx = ByteArray(w * h)
            for (i in 0 until n) {
                if (cancelled()) throw CancellationException("cancelled")
                val b = render(i)
                b.getPixels(px, 0, w, 0, 0, w, h)
                b.recycle()
                for (k in px.indices) {
                    val c = px[k]
                    if ((c ushr 24) < 128) {
                        idx[k] = transIdx.toByte()
                    } else {
                        val key = (((c shr 19) and 31) shl 10) or (((c shr 11) and 31) shl 5) or ((c shr 3) and 31)
                        var v = cache[key]
                        if (v < 0) {
                            val r = ((key shr 10) and 31) * 255 / 31
                            val g = ((key shr 5) and 31) * 255 / 31
                            val bl = (key and 31) * 255 / 31
                            var best = 0; var bd = Int.MAX_VALUE
                            for (p in 0 until count) {
                                val dr = pr[p] - r; val dg = pg[p] - g; val db = pb[p] - bl
                                val d = dr * dr + dg * dg + db * db
                                if (d < bd) { bd = d; best = p }
                            }
                            v = best
                            cache[key] = v
                        }
                        idx[k] = v.toByte()
                    }
                }
                // graphic control extension
                out.write(0x21); out.write(0xF9); out.write(4)
                out.write((2 shl 2) or (if (transparent) 1 else 0))
                writeShort(out, delaysCs[i].coerceAtLeast(2))
                out.write(transIdx); out.write(0)
                // image descriptor
                out.write(0x2C); writeShort(out, 0); writeShort(out, 0); writeShort(out, w); writeShort(out, h); out.write(0)
                out.write(8)
                val data = lzw(idx)
                var pos = 0
                while (pos < data.size) {
                    val len = minOf(255, data.size - pos)
                    out.write(len)
                    out.write(data, pos, len)
                    pos += len
                }
                out.write(0)
                onProgress(0.3f + 0.7f * (i + 1) / n)
            }
            out.write(0x3B)
        }
    }

    private fun writeShort(o: OutputStream, v: Int) { o.write(v and 0xFF); o.write((v shr 8) and 0xFF) }

    private fun lzw(data: ByteArray): ByteArray {
        val minSize = 8
        val clear = 1 shl minSize
        val eoi = clear + 1
        val out = ByteArrayOutputStream(data.size / 2 + 16)
        var bitBuf = 0
        var bitCnt = 0
        fun emit(code: Int, size: Int) {
            bitBuf = bitBuf or (code shl bitCnt)
            bitCnt += size
            while (bitCnt >= 8) {
                out.write(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCnt -= 8
            }
        }
        val tableSize = 1 shl 13
        val tKeys = IntArray(tableSize) { -1 }
        val tVals = IntArray(tableSize)
        var nextCode = eoi + 1
        var codeSize = minSize + 1
        emit(clear, codeSize)
        if (data.isEmpty()) { emit(eoi, codeSize); if (bitCnt > 0) out.write(bitBuf and 0xFF); return out.toByteArray() }
        var prefix = data[0].toInt() and 0xFF
        for (i in 1 until data.size) {
            val c = data[i].toInt() and 0xFF
            val key = (prefix shl 8) or c
            var slot = (key * -1640531535) ushr (32 - 13)
            var found = -1
            while (tKeys[slot] != -1) {
                if (tKeys[slot] == key) { found = tVals[slot]; break }
                slot = (slot + 1) and (tableSize - 1)
            }
            if (found >= 0) {
                prefix = found
            } else {
                emit(prefix, codeSize)
                if (nextCode == 4096) {
                    emit(clear, codeSize)
                    java.util.Arrays.fill(tKeys, -1)
                    nextCode = eoi + 1
                    codeSize = minSize + 1
                } else {
                    if (nextCode >= (1 shl codeSize)) codeSize++
                    tKeys[slot] = key
                    tVals[slot] = nextCode++
                }
                prefix = c
            }
        }
        emit(prefix, codeSize)
        if (nextCode >= (1 shl codeSize) && codeSize < 12) codeSize++
        emit(eoi, codeSize)
        if (bitCnt > 0) out.write(bitBuf and 0xFF)
        return out.toByteArray()
    }
}

/** H.264 MP4 writer using MediaCodec (YUV420 flexible input buffers) + MediaMuxer. */
object Mp4Exporter {

    fun export(
        file: File, w: Int, h: Int, fps: Int, bitrate: Int, seq: IntArray,
        render: (Int) -> Bitmap, onProgress: (Float) -> Unit, cancelled: () -> Boolean,
        audioFile: File? = null, audioStartUs: Long = 0L
    ): Boolean {
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, w, h)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val codec = MediaCodec.createEncoderByType(mime)
        var muxer: MediaMuxer? = null
        var muxStarted = false
        var lastBmp: Bitmap? = null
        var audioWritten = false
        var audioTrack = -1
        var audioFmt: MediaFormat? = null
        var extractor: MediaExtractor? = null
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (audioFile != null) {
                try {
                    val ex = MediaExtractor()
                    ex.setDataSource(audioFile.path)
                    for (ti in 0 until ex.trackCount) {
                        val f = ex.getTrackFormat(ti)
                        if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/mp4a") == true) {
                            ex.selectTrack(ti)
                            extractor = ex
                            audioFmt = f
                            break
                        }
                    }
                    if (extractor == null) ex.release()
                } catch (_: Exception) {
                    extractor = null
                    audioFmt = null
                }
            }
            var track = -1
            var done = false
            val info = MediaCodec.BufferInfo()
            val mux = muxer

            fun drain(timeoutUs: Long) {
                while (true) {
                    val oi = codec.dequeueOutputBuffer(info, timeoutUs)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) return
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        track = mux.addTrack(codec.outputFormat)
                        audioFmt?.let { audioTrack = mux.addTrack(it) }
                        mux.start()
                        muxStarted = true
                    } else if (oi >= 0) {
                        val buf = codec.getOutputBuffer(oi)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                        if (info.size > 0 && muxStarted && buf != null) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            mux.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { done = true; return }
                    }
                }
            }

            val pixels = IntArray(w * h)
            var lastIdx = -1
            for (n in seq.indices) {
                if (cancelled()) throw CancellationException("cancelled")
                if (seq[n] != lastIdx) {
                    lastBmp?.recycle()
                    val b = render(seq[n])
                    b.getPixels(pixels, 0, w, 0, 0, w, h)
                    lastBmp = b
                    lastIdx = seq[n]
                }
                var queued = false
                while (!queued) {
                    val ii = codec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val img = codec.getInputImage(ii) ?: throw IllegalStateException("Encoder gave no input image")
                        fillImage(img, pixels, w, h)
                        codec.queueInputBuffer(ii, 0, w * h * 3 / 2, n * 1_000_000L / fps, 0)
                        queued = true
                    }
                    drain(0)
                    if (cancelled()) throw CancellationException("cancelled")
                }
                onProgress(0.95f * (n + 1) / seq.size)
            }
            var eos = false
            while (!eos) {
                val ii = codec.dequeueInputBuffer(10000)
                if (ii >= 0) {
                    codec.queueInputBuffer(ii, 0, 0, seq.size * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    eos = true
                }
                drain(0)
            }
            while (!done) {
                if (cancelled()) throw CancellationException("cancelled")
                drain(10000)
            }
            val ex = extractor
            if (ex != null && audioTrack >= 0 && muxStarted) {
                val abuf = java.nio.ByteBuffer.allocate(512 * 1024)
                val ai = MediaCodec.BufferInfo()
                val durationUs = seq.size * 1_000_000L / fps
                while (true) {
                    if (cancelled()) throw CancellationException("cancelled")
                    abuf.clear()
                    val n = ex.readSampleData(abuf, 0)
                    if (n < 0) break
                    val t = ex.sampleTime + audioStartUs
                    if (t > durationUs) break
                    val fl = if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    ai.set(0, n, t, fl)
                    mux.writeSampleData(audioTrack, abuf, ai)
                    ex.advance()
                }
                audioWritten = true
            }
            onProgress(1f)
        } finally {
            lastBmp?.recycle()
            try { extractor?.release() } catch (_: Exception) {}
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            try { if (muxStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
        return audioWritten
    }

    private fun fillImage(img: Image, px: IntArray, w: Int, h: Int) {
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yb = yP.buffer; val ub = uP.buffer; val vb = vP.buffer
        for (y in 0 until h) {
            val row = y * yP.rowStride
            for (x in 0 until w) {
                val c = px[y * w + x]
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                yb.put(row + x * yP.pixelStride, (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(16, 235).toByte())
            }
        }
        for (y in 0 until h / 2) {
            for (x in 0 until w / 2) {
                val c = px[(y * 2) * w + x * 2]
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(16, 240)
                val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(16, 240)
                ub.put(y * uP.rowStride + x * uP.pixelStride, u.toByte())
                vb.put(y * vP.rowStride + x * vP.pixelStride, v.toByte())
            }
        }
    }
}

/** Which output heights (16:9) the device's H.264 encoder can really handle (4K only where supported). */
object Mp4Support {
    fun supportedHeights(): List<Int> {
        val infos = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { ci ->
                ci.isEncoder && ci.supportedTypes.any { it.equals("video/avc", true) }
            }
        } catch (_: Throwable) {
            emptyList()
        }
        fun ok(w: Int, h: Int) = infos.any {
            try { it.getCapabilitiesForType("video/avc").videoCapabilities.isSizeSupported(w, h) } catch (_: Exception) { false }
        }
        return listOf(480, 720, 1080, 1440, 2160).filter { h -> ok((h * 16 / 9 / 2) * 2, h) }
    }
}
