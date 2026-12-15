package com.fatih.fatixpaint.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import com.fatih.fatixpaint.core.AnimInfo
import com.fatih.fatixpaint.core.AudioClip
import com.fatih.fatixpaint.core.BlendMode
import com.fatih.fatixpaint.core.Frame
import com.fatih.fatixpaint.core.HybridInfo
import com.fatih.fatixpaint.core.PaintDocument
import com.fatih.fatixpaint.core.PaintLayer
import com.fatih.fatixpaint.core.Scene3D
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * .fatixpaint = ZIP archive.
 *  v1 (drawing):   manifest.json, layers/<id>.png, thumbnail.png
 *  v2 (animation): manifest.json (+ "animation" block), frames/<frameId>/<trackId>.png, thumbnail.png
 * Newer format versions are refused (never silently dropped).
 */
object ProjectFormat {
    const val VERSION = 8
    const val MANIFEST = "manifest.json"
    const val THUMB = "thumbnail.png"

    /** Call when a cel bitmap becomes editable again so its cached PNG is never reused. */
    fun invalidate(b: Bitmap) = PngCache.invalidate(b)

    /** Re-encoding every frame on each autosave is slow; unchanged (non-bound) cels reuse their PNG bytes. */
    private object PngCache {
        private class Entry(val bytes: ByteArray)
        private val map = java.util.WeakHashMap<Bitmap, Entry>()
        @Volatile private var epoch = 0
        private const val CAP = 96L * 1024 * 1024

        fun invalidate(b: Bitmap) {
            synchronized(this) {
                epoch++
                map.remove(b)
            }
        }

        fun bytes(b: Bitmap): ByteArray {
            val startEpoch: Int
            synchronized(this) {
                map[b]?.let { return it.bytes }
                startEpoch = epoch
            }
            val bos = java.io.ByteArrayOutputStream()
            if (!b.compress(Bitmap.CompressFormat.PNG, 100, bos)) throw IOException("PNG encode failed for a frame cel")
            val arr = bos.toByteArray()
            synchronized(this) {
                if (epoch == startEpoch && map.values.sumOf { it.bytes.size.toLong() } + arr.size <= CAP) map[b] = Entry(arr)
            }
            return arr
        }
    }

    class Meta(val id: String, val name: String, val type: String, val createdAt: Long, val modifiedAt: Long)
    class Loaded(val meta: Meta, val doc: PaintDocument, val anim: AnimInfo? = null, val scene: Scene3D? = null, val hybrid: HybridInfo? = null)

    fun write(
        out: OutputStream, meta: Meta, doc: PaintDocument, thumb: Bitmap?, anim: AnimInfo? = null,
        sceneJson: JSONObject? = null, hybrid: HybridInfo? = null, textures: Map<String, Bitmap> = emptyMap()
    ) {
        val zip = ZipOutputStream(BufferedOutputStream(out))
        zip.setLevel(1)
        val layersJson = JSONArray()
        for (l in doc.layers) {
            val lj = JSONObject().put("id", l.id).put("name", l.name).put("visible", l.visible)
                .put("opacity", l.opacity.toDouble()).put("locked", l.locked)
                .put("blend", l.blend.name).put("clip", l.clip).put("alphaLock", l.alphaLock)
            if (anim == null) lj.put("file", "layers/${l.id}.png")
            if (anim == null && l.mask != null) lj.put("mask", "layers/${l.id}.mask.png")
            layersJson.put(lj)
        }
        val m = JSONObject()
            .put("formatVersion", if ((anim?.audioTracks?.size ?: 0) > 1) 8 else if (doc.backgroundBitmap != null) 8 else if (doc.layers.any { it.usesAdvancedFlags }) 7 else if (anim?.audioTracks?.isNotEmpty() == true || anim?.audio != null || hybrid?.cameraKeys?.isNotEmpty() == true) 6 else if (sceneJson != null) 4 else if (anim != null) 2 else 1).put("app", "Fati-X Paint")
            .put("id", meta.id).put("name", meta.name).put("type", meta.type)
            .put("createdAt", meta.createdAt).put("modifiedAt", meta.modifiedAt)
            .put("width", doc.width).put("height", doc.height)
            .put("background", doc.background).put("activeLayer", doc.activeLayer)
            .put("layers", layersJson)
        if (doc.backgroundBitmap != null) m.put("backgroundImage", "background/image.png")
        if (anim != null) {
            val fa = JSONArray()
            for (f in anim.frames) {
                val ca = JSONArray()
                for (l in doc.layers) if (f.cels.containsKey(l.id)) {
                    ca.put(JSONObject().put("track", l.id).put("file", "frames/${f.id}/${l.id}.png"))
                }
                fa.put(JSONObject().put("id", f.id).put("hold", f.hold).put("cels", ca))
            }
            val aj = JSONObject().put("fps", anim.fps).put("current", anim.current)
                .put("onionEnabled", anim.onionEnabled).put("onionPrev", anim.onionPrev)
                .put("onionNext", anim.onionNext).put("onionOpacity", anim.onionOpacity.toDouble())
                .put("frames", fa)
            val tracks = if (anim.audioTracks.isNotEmpty()) anim.audioTracks else listOfNotNull(anim.audio)
            val audioArray = JSONArray()
            tracks.forEach { a ->
                audioArray.put(JSONObject().put("id", a.id).put("file", "audio/${a.id}.${a.ext}")
                    .put("name", a.name).put("ext", a.ext).put("volume", a.volume.toDouble()).put("startFrame", a.startFrame))
            }
            if (audioArray.length() > 0) aj.put("audioTracks", audioArray)
            m.put("animation", aj)
        }
        if (sceneJson != null) {
            m.put("scene", sceneJson)
            val hy = hybrid ?: HybridInfo()
            val hj = JSONObject().put("turntable", hy.turntable).put("matchLength", hy.matchLength)
            val ck = JSONArray()
            for ((cf, cv) in hy.cameraKeys) ck.put(JSONObject().put("f", cf).put("v", JSONArray(cv.map { it.toDouble() })))
            hj.put("cameraKeys", ck)
            hy.bakeTrackId?.let { hj.put("bakeTrack", it) }
            m.put("hybrid", hj)
        }
        zip.putNextEntry(ZipEntry(MANIFEST))
        zip.write(m.toString().toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        doc.backgroundBitmap?.let { bg ->
            zip.putNextEntry(ZipEntry("background/image.png"))
            if (!bg.compress(Bitmap.CompressFormat.PNG, 100, zip)) throw IOException("PNG encode failed for background image")
            zip.closeEntry()
        }
        for ((tid, tb) in textures) {
            zip.putNextEntry(ZipEntry("textures/$tid.png"))
            if (!tb.compress(Bitmap.CompressFormat.PNG, 100, zip)) throw IOException("PNG encode failed for a texture")
            zip.closeEntry()
        }
        if (anim == null) {
            for (l in doc.layers) {
                zip.putNextEntry(ZipEntry("layers/${l.id}.png"))
                if (!l.bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)) throw IOException("PNG encode failed for ${l.name}")
                zip.closeEntry()
                l.mask?.let { mk ->
                    val mb = Bitmap.createBitmap(mk.width, mk.height, Bitmap.Config.ARGB_8888)
                    Canvas(mb).drawBitmap(mk, 0f, 0f, Paint().apply { color = 0xFFFFFFFF.toInt() })
                    zip.putNextEntry(ZipEntry("layers/${l.id}.mask.png"))
                    mb.compress(Bitmap.CompressFormat.PNG, 100, zip)
                    zip.closeEntry()
                    mb.recycle()
                }
            }
        } else {
            for (f in anim.frames) for (l in doc.layers) {
                val cel = f.cels[l.id] ?: continue
                zip.putNextEntry(ZipEntry("frames/${f.id}/${l.id}.png"))
                zip.write(PngCache.bytes(cel))
                zip.closeEntry()
            }
        }
        anim?.let { an ->
            val tracks = if (an.audioTracks.isNotEmpty()) an.audioTracks else listOfNotNull(an.audio)
            tracks.forEach { a ->
                zip.putNextEntry(ZipEntry("audio/${a.id}.${a.ext}"))
                zip.write(a.bytes)
                zip.closeEntry()
            }
        }
        if (thumb != null) {
            zip.putNextEntry(ZipEntry(THUMB))
            thumb.compress(Bitmap.CompressFormat.PNG, 90, zip)
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    private fun checkVersion(m: JSONObject) {
        val v = m.optInt("formatVersion", 0)
        if (v < 1) throw IOException("Not a valid .fatixpaint project")
        if (v > VERSION) throw IOException("This project was made by a newer Fati-X Paint (format $v). Update the app to open it.")
    }

    fun readManifest(input: InputStream): JSONObject {
        ZipInputStream(BufferedInputStream(input)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name == MANIFEST) {
                    val m = JSONObject(String(z.readBytes(), Charsets.UTF_8))
                    checkVersion(m)
                    return m
                }
                e = z.nextEntry
            }
        }
        throw IOException("Not a valid .fatixpaint file (manifest missing)")
    }

    fun readEntry(input: InputStream, name: String): ByteArray? {
        ZipInputStream(BufferedInputStream(input)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name == name) return z.readBytes()
                e = z.nextEntry
            }
        }
        return null
    }

    private fun decode(bytes: ByteArray, w: Int, h: Int, what: String): Bitmap {
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: throw IOException("Image is corrupt: $what")
        if (bmp.width != w || bmp.height != h || !bmp.isMutable) {
            val fixed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(fixed).drawBitmap(bmp, 0f, 0f, null)
            bmp.recycle()
            bmp = fixed
        }
        return bmp
    }

    fun read(input: InputStream): Loaded {
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(BufferedInputStream(input)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory) entries[e.name] = z.readBytes()
                e = z.nextEntry
            }
        }
        val mb = entries[MANIFEST] ?: throw IOException("Project manifest missing")
        val m = JSONObject(String(mb, Charsets.UTF_8))
        checkVersion(m)
        val w = m.getInt("width")
        val h = m.getInt("height")
        val arr = m.getJSONArray("layers")
        val an = m.optJSONObject("animation")
        val layers = mutableListOf<PaintLayer>()
        for (i in 0 until arr.length()) {
            val lj = arr.getJSONObject(i)
            val bmp = if (an != null) Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) else {
                val bytes = entries[lj.getString("file")] ?: throw IOException("Layer data missing: ${lj.optString("name")}")
                decode(bytes, w, h, lj.optString("name"))
            }
            layers.add(
                PaintLayer(
                    id = lj.getString("id"), name = lj.getString("name"), bitmap = bmp,
                    visible = lj.optBoolean("visible", true),
                    opacity = lj.optDouble("opacity", 1.0).toFloat(),
                    locked = lj.optBoolean("locked", false),
                    blend = try { BlendMode.valueOf(lj.optString("blend", "NORMAL")) } catch (_: Exception) { BlendMode.NORMAL },
                    clip = lj.optBoolean("clip", false),
                    alphaLock = lj.optBoolean("alphaLock", false)
                ).also { pl ->
                    val mf = lj.optString("mask", "")
                    if (mf.isNotEmpty()) {
                        val mbytes = entries[mf] ?: throw IOException("Layer mask data missing: ${pl.name}")
                        val mb = decode(mbytes, w, h, "mask of ${pl.name}")
                        val a8 = mb.extractAlpha().copy(Bitmap.Config.ALPHA_8, true)
                        mb.recycle()
                        pl.mask = a8
                    }
                }
            )
        }
        if (layers.isEmpty()) throw IOException("Project has no layers")
        val bgName = m.optString("backgroundImage", "")
        val bgBitmap = if (bgName.isNotEmpty()) {
            val bytes = entries[bgName] ?: throw IOException("Background image data missing")
            decode(bytes, w, h, "background image")
        } else null
        val doc = PaintDocument(w, h, m.optInt("background", Color.WHITE), layers, m.optInt("activeLayer", 0).coerceIn(0, layers.size - 1), bgBitmap)
        val meta = Meta(m.optString("id"), m.optString("name", "Untitled"), m.optString("type", "Drawing"),
            m.optLong("createdAt"), m.optLong("modifiedAt"))
        var anim: AnimInfo? = null
        if (an != null) {
            val frames = mutableListOf<Frame>()
            val fa = an.getJSONArray("frames")
            for (i in 0 until fa.length()) {
                val fj = fa.getJSONObject(i)
                val f = Frame(fj.getString("id"), fj.optInt("hold", 1).coerceIn(1, 99))
                val ca = fj.getJSONArray("cels")
                for (k in 0 until ca.length()) {
                    val cj = ca.getJSONObject(k)
                    val bytes = entries[cj.getString("file")] ?: throw IOException("Frame ${i + 1} image missing")
                    f.cels[cj.getString("track")] = decode(bytes, w, h, "frame ${i + 1}")
                }
                frames.add(f)
            }
            if (frames.isEmpty()) frames.add(Frame())
            anim = AnimInfo(
                fps = an.optInt("fps", 12).coerceIn(1, 60), frames = frames,
                current = an.optInt("current", 0).coerceIn(0, frames.size - 1),
                onionEnabled = an.optBoolean("onionEnabled", true),
                onionPrev = an.optInt("onionPrev", 1).coerceIn(0, 3),
                onionNext = an.optInt("onionNext", 1).coerceIn(0, 3),
                onionOpacity = an.optDouble("onionOpacity", 0.35).toFloat().coerceIn(0.05f, 0.9f)
            )
            val audioTracks = an.optJSONArray("audioTracks")
            if (audioTracks != null) {
                for (i in 0 until audioTracks.length()) {
                    val aj = audioTracks.getJSONObject(i)
                    val bytes = entries[aj.optString("file")] ?: throw IOException("Audio data of track ${i + 1} is missing")
                    anim!!.audioTracks.add(AudioClip(aj.optString("name", "audio"), aj.optString("ext", "m4a"), bytes,
                        aj.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f), aj.optInt("startFrame", 0).coerceAtLeast(0), aj.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }))
                }
                anim!!.audio = anim!!.audioTracks.firstOrNull()
            } else an.optJSONObject("audio")?.let { aj ->
                val bytes = entries[aj.optString("file")] ?: throw IOException("Audio data of this project is missing")
                val legacy = AudioClip(aj.optString("name", "audio"), aj.optString("ext", "m4a"), bytes,
                    aj.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f), aj.optInt("startFrame", 0).coerceAtLeast(0))
                anim!!.audio = legacy
                anim!!.audioTracks.add(legacy)
            }
        }
        var scene: Scene3D? = null
        var hybrid: HybridInfo? = null
        val sj = m.optJSONObject("scene")
        if (sj != null && an != null) {
            val tex = HashMap<String, Bitmap>()
            for ((name, bytes) in entries) {
                if (name.startsWith("textures/") && name.endsWith(".png")) {
                    val tb = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Texture is corrupt")
                    tex[name.removePrefix("textures/").removeSuffix(".png")] = tb
                }
            }
            scene = Scene3D.fromJson(sj, tex)
            val hj = m.optJSONObject("hybrid")
            hybrid = HybridInfo(hj?.optString("bakeTrack", "")?.ifEmpty { null }, hj?.optBoolean("turntable", false) ?: false, hj?.optBoolean("matchLength", true) ?: true)
            hj?.optJSONArray("cameraKeys")?.let { ck ->
                for (q in 0 until ck.length()) {
                    val kj = ck.getJSONObject(q)
                    val va = kj.getJSONArray("v")
                    if (va.length() >= 6) hybrid!!.cameraKeys[kj.getInt("f")] = FloatArray(6) { va.getDouble(it).toFloat() }
                }
            }
        }
        return Loaded(meta, doc, anim, scene, hybrid)
    }

    /** v3 "3D" project: manifest.json with embedded scene + textures/<id>.png */
    fun writeScene(out: OutputStream, meta: Meta, sceneJson: JSONObject, textures: Map<String, Bitmap>) {
        val zip = ZipOutputStream(BufferedOutputStream(out))
        zip.setLevel(1)
        val m = JSONObject()
            .put("formatVersion", 3).put("app", "Fati-X Paint")
            .put("id", meta.id).put("name", meta.name).put("type", "3D")
            .put("createdAt", meta.createdAt).put("modifiedAt", meta.modifiedAt)
            .put("width", 1).put("height", 1).put("background", 0).put("activeLayer", 0)
            .put("layers", JSONArray()).put("scene", sceneJson)
        zip.putNextEntry(ZipEntry(MANIFEST))
        zip.write(m.toString().toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        for ((id, bmp) in textures) {
            zip.putNextEntry(ZipEntry("textures/$id.png"))
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, zip)) throw IOException("PNG encode failed for a texture")
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    fun readScene(input: InputStream): Scene3D {
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(BufferedInputStream(input)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory) entries[e.name] = z.readBytes()
                e = z.nextEntry
            }
        }
        val mb = entries[MANIFEST] ?: throw IOException("Project manifest missing")
        val m = JSONObject(String(mb, Charsets.UTF_8))
        checkVersion(m)
        val sj = m.optJSONObject("scene") ?: throw IOException("This is not a 3D project")
        val textures = HashMap<String, Bitmap>()
        for ((name, bytes) in entries) {
            if (name.startsWith("textures/") && name.endsWith(".png")) {
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Texture is corrupt")
                textures[name.removePrefix("textures/").removeSuffix(".png")] = bmp
            }
        }
        return Scene3D.fromJson(sj, textures)
    }
}
