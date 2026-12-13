package com.fatih.fatixpaint.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.fatih.fatixpaint.core.AnimInfo
import com.fatih.fatixpaint.core.Frame
import com.fatih.fatixpaint.core.HybridInfo
import com.fatih.fatixpaint.core.PaintDocument
import com.fatih.fatixpaint.core.PaintLayer
import com.fatih.fatixpaint.core.Scene3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

class ProjectRepository(private val ctx: Context, private val dao: ProjectDao) {
    val projects: Flow<List<ProjectEntity>> = dao.observeAll()

    private val dir = File(ctx.filesDir, "projects").also { it.mkdirs() }
    private val thumbs = File(ctx.filesDir, "thumbs").also { it.mkdirs() }
    private val mutex = Mutex()

    fun file(id: String) = File(dir, "$id.fatixpaint")
    fun thumbFile(id: String) = File(thumbs, "$id.png")

    suspend fun get(id: String): ProjectEntity? = dao.get(id)

    fun load(id: String): ProjectFormat.Loaded = file(id).inputStream().use { ProjectFormat.read(it) }

    suspend fun create(name: String, type: String, w: Int, h: Int, transparent: Boolean, fps: Int = 12): String =
        withContext(Dispatchers.IO) {
            val id = UUID.randomUUID().toString()
            val bg = if (transparent) 0 else Color.WHITE
            val doc = PaintDocument(w, h, bg, mutableListOf(PaintLayer(name = "Layer 1", bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888))))
            val now = System.currentTimeMillis()
            try {
                val anim = if (type == "Animation" || type == "Hybrid") AnimInfo(fps, mutableListOf(Frame())) else null
                val sj = if (type == "Hybrid") Scene3D.default().toJson() else null
                write(ProjectEntity(id, name, type, w, h, now, now, "New"), doc, anim, sj, if (sj != null) HybridInfo() else null)
            } finally {
                doc.recycle()
            }
            id
        }

    suspend fun save(
        e: ProjectEntity, doc: PaintDocument, anim: AnimInfo? = null,
        sceneJson: JSONObject? = null, hybrid: HybridInfo? = null, textures: Map<String, Bitmap> = emptyMap()
    ) = withContext(Dispatchers.IO) { write(e, doc, anim, sceneJson, hybrid, textures) }

    private suspend fun write(
        e: ProjectEntity, doc: PaintDocument, anim: AnimInfo? = null,
        sceneJson: JSONObject? = null, hybrid: HybridInfo? = null, textures: Map<String, Bitmap> = emptyMap()
    ) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val meta = ProjectFormat.Meta(e.id, e.name, e.type, e.createdAt, now)
            val thumb = makeThumb(doc)
            try {
                val target = file(e.id)
                val tmp = File(dir, "${e.id}.tmp")
                tmp.outputStream().use { ProjectFormat.write(it, meta, doc, thumb, anim, sceneJson, hybrid, textures) }
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                thumbFile(e.id).outputStream().use { thumb.compress(Bitmap.CompressFormat.PNG, 90, it) }
            } finally {
                thumb.recycle()
            }
            dao.upsert(e.copy(width = doc.width, height = doc.height, modifiedAt = now, status = "Saved"))
        }
    }

    private fun makeThumb(doc: PaintDocument): Bitmap {
        val full = doc.compose(true)
        val s = min(1f, 320f / max(full.width, full.height))
        val t = Bitmap.createScaledBitmap(full, max(1, (full.width * s).toInt()), max(1, (full.height * s).toInt()), true)
        if (t !== full) full.recycle()
        return t
    }

    suspend fun rename(id: String, name: String) = withContext(Dispatchers.IO) {
        dao.get(id)?.let { dao.upsert(it.copy(name = name, modifiedAt = System.currentTimeMillis())) }
        Unit
    }

    suspend fun duplicate(id: String): String = withContext(Dispatchers.IO) {
        val src = dao.get(id) ?: throw IOException("Project not found")
        val nid = UUID.randomUUID().toString()
        mutex.withLock {
            file(id).copyTo(file(nid))
            if (thumbFile(id).exists()) thumbFile(id).copyTo(thumbFile(nid))
        }
        val now = System.currentTimeMillis()
        dao.upsert(src.copy(id = nid, name = "${src.name} copy", createdAt = now, modifiedAt = now, status = "Saved"))
        nid
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            file(id).delete()
            thumbFile(id).delete()
        }
        dao.delete(id)
    }

    suspend fun importFrom(uri: Uri): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val tmp = File(dir, "$id.import")
        try {
            ctx.contentResolver.openInputStream(uri).use { ins ->
                requireNotNull(ins) { "Cannot open the selected file" }
                tmp.outputStream().use { ins.copyTo(it) }
            }
            val m = tmp.inputStream().use { ProjectFormat.readManifest(it) }
            val thumb = tmp.inputStream().use { ProjectFormat.readEntry(it, ProjectFormat.THUMB) }
            Files.move(tmp.toPath(), file(id).toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (thumb != null) thumbFile(id).writeBytes(thumb)
            val now = System.currentTimeMillis()
            dao.upsert(ProjectEntity(id, m.optString("name", "Imported project"), m.optString("type", "Drawing"),
                m.getInt("width"), m.getInt("height"), now, now, "Imported"))
            id
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    suspend fun exportTo(id: String, uri: Uri) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ctx.contentResolver.openOutputStream(uri, "w").use { out ->
                requireNotNull(out) { "Cannot write to the selected location" }
                file(id).inputStream().use { it.copyTo(out) }
            }
        }
    }

    /** Re-registers project files that exist on disk but are missing from the database. */
    suspend fun recoverOrphans() = withContext(Dispatchers.IO) {
        val known = dao.all().map { it.id }.toSet()
        dir.listFiles()?.filter { it.extension == "fatixpaint" && it.nameWithoutExtension !in known }?.forEach { f ->
            try {
                val m = f.inputStream().use { ProjectFormat.readManifest(it) }
                dao.upsert(ProjectEntity(f.nameWithoutExtension, m.optString("name", "Recovered project"),
                    m.optString("type", "Drawing"), m.getInt("width"), m.getInt("height"),
                    m.optLong("createdAt", f.lastModified()), f.lastModified(), "Recovered"))
            } catch (_: Exception) {
            }
        }
    }

    // ---------- 3D projects ----------

    suspend fun createScene(name: String): String = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val e = ProjectEntity(id, name, "3D", 1, 1, now, now, "New")
        saveScene(e, Scene3D.default().toJson(), emptyMap())
        id
    }

    fun loadScene(id: String): Scene3D = file(id).inputStream().use { ProjectFormat.readScene(it) }

    suspend fun saveScene(e: ProjectEntity, sceneJson: JSONObject, textures: Map<String, Bitmap>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            val meta = ProjectFormat.Meta(e.id, e.name, "3D", e.createdAt, now)
            val tmp = File(dir, "${e.id}.tmp")
            tmp.outputStream().use { ProjectFormat.writeScene(it, meta, sceneJson, textures) }
            Files.move(tmp.toPath(), file(e.id).toPath(), StandardCopyOption.REPLACE_EXISTING)
            dao.upsert(e.copy(modifiedAt = now, status = "Saved"))
        }
    }

    // ---------- backup / restore / storage ----------

    suspend fun storageUsed(): Long = withContext(Dispatchers.IO) {
        (dir.listFiles()?.sumOf { it.length() } ?: 0L) + (thumbs.listFiles()?.sumOf { it.length() } ?: 0L)
    }

    /** Writes every project into one zip. Returns the number of projects saved. */
    suspend fun backupTo(uri: Uri): Int = withContext(Dispatchers.IO) {
        var count = 0
        mutex.withLock {
            ctx.contentResolver.openOutputStream(uri, "w").use { out ->
                requireNotNull(out) { "Cannot write to the selected location" }
                java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(out)).use { z ->
                    z.setLevel(1)
                    for (p in dao.all()) {
                        val f = file(p.id)
                        if (!f.exists()) continue
                        val safe = p.name.replace(Regex("[^A-Za-z0-9 _-]"), "_").take(40).trim().ifEmpty { "project" }
                        z.putNextEntry(java.util.zip.ZipEntry("projects/$safe-${p.id.take(8)}.fatixpaint"))
                        f.inputStream().use { it.copyTo(z) }
                        z.closeEntry()
                        count++
                    }
                }
            }
        }
        count
    }

    /** Adds every project from a backup zip as a NEW project (existing projects are never overwritten). */
    suspend fun restoreFrom(uri: Uri): Int = withContext(Dispatchers.IO) {
        var count = 0
        ctx.contentResolver.openInputStream(uri).use { ins ->
            requireNotNull(ins) { "Cannot open the selected file" }
            java.util.zip.ZipInputStream(java.io.BufferedInputStream(ins)).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (!e.isDirectory && e.name.endsWith(".fatixpaint")) {
                        val id = UUID.randomUUID().toString()
                        val tmp = File(dir, "$id.import")
                        try {
                            tmp.outputStream().use { z.copyTo(it) }
                            val m = tmp.inputStream().use { ProjectFormat.readManifest(it) }
                            val thumb = tmp.inputStream().use { ProjectFormat.readEntry(it, ProjectFormat.THUMB) }
                            Files.move(tmp.toPath(), file(id).toPath(), StandardCopyOption.REPLACE_EXISTING)
                            if (thumb != null) thumbFile(id).writeBytes(thumb)
                            val now = System.currentTimeMillis()
                            dao.upsert(ProjectEntity(id, m.optString("name", "Restored project"), m.optString("type", "Drawing"),
                                m.getInt("width"), m.getInt("height"), now, now, "Restored"))
                            count++
                        } catch (t: Throwable) {
                            tmp.delete()
                            throw java.io.IOException("Backup entry “${e.name}” is invalid (${t.message}). $count projects were restored before it.")
                        }
                    }
                    e = z.nextEntry
                }
            }
        }
        count
    }
}
