package com.fatih.fatixpaint.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.fatih.fatixpaint.core.PaintDocument
import com.fatih.fatixpaint.core.PaintLayer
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
 * .fatixpaint = ZIP archive:
 *   manifest.json        (formatVersion, canvas, layers[])
 *   layers/<id>.png      (one PNG per layer)
 *   thumbnail.png        (preview)
 * Newer format versions are refused (never silently dropped).
 */
object ProjectFormat {
    const val VERSION = 1
    const val MANIFEST = "manifest.json"
    const val THUMB = "thumbnail.png"

    class Meta(val id: String, val name: String, val type: String, val createdAt: Long, val modifiedAt: Long)
    class Loaded(val meta: Meta, val doc: PaintDocument)

    fun write(out: OutputStream, meta: Meta, doc: PaintDocument, thumb: Bitmap?) {
        val zip = ZipOutputStream(BufferedOutputStream(out))
        zip.setLevel(1)
        val layersJson = JSONArray()
        for (l in doc.layers) {
            layersJson.put(
                JSONObject().put("id", l.id).put("name", l.name).put("visible", l.visible)
                    .put("opacity", l.opacity.toDouble()).put("locked", l.locked)
                    .put("file", "layers/${l.id}.png")
            )
        }
        val m = JSONObject()
            .put("formatVersion", VERSION).put("app", "Fati-X Paint")
            .put("id", meta.id).put("name", meta.name).put("type", meta.type)
            .put("createdAt", meta.createdAt).put("modifiedAt", meta.modifiedAt)
            .put("width", doc.width).put("height", doc.height)
            .put("background", doc.background).put("activeLayer", doc.activeLayer)
            .put("layers", layersJson)
        zip.putNextEntry(ZipEntry(MANIFEST))
        zip.write(m.toString().toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        for (l in doc.layers) {
            zip.putNextEntry(ZipEntry("layers/${l.id}.png"))
            if (!l.bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)) throw IOException("PNG encode failed for ${l.name}")
            zip.closeEntry()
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
        val layers = mutableListOf<PaintLayer>()
        for (i in 0 until arr.length()) {
            val lj = arr.getJSONObject(i)
            val bytes = entries[lj.getString("file")] ?: throw IOException("Layer data missing: ${lj.optString("name")}")
            val opts = BitmapFactory.Options().apply {
                inMutable = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                ?: throw IOException("Layer image is corrupt: ${lj.optString("name")}")
            if (bmp.width != w || bmp.height != h || !bmp.isMutable) {
                val fixed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(fixed).drawBitmap(bmp, 0f, 0f, null)
                bmp.recycle()
                bmp = fixed
            }
            layers.add(
                PaintLayer(
                    id = lj.getString("id"), name = lj.getString("name"), bitmap = bmp,
                    visible = lj.optBoolean("visible", true),
                    opacity = lj.optDouble("opacity", 1.0).toFloat(),
                    locked = lj.optBoolean("locked", false)
                )
            )
        }
        if (layers.isEmpty()) throw IOException("Project has no layers")
        val doc = PaintDocument(w, h, m.optInt("background", Color.WHITE), layers, m.optInt("activeLayer", 0).coerceIn(0, layers.size - 1))
        val meta = Meta(m.optString("id"), m.optString("name", "Untitled"), m.optString("type", "Drawing"),
            m.optLong("createdAt"), m.optLong("modifiedAt"))
        return Loaded(meta, doc)
    }
}
