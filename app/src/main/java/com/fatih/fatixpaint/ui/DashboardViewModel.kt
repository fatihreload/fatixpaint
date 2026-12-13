package com.fatih.fatixpaint.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fatih.fatixpaint.FatiXApp
import com.fatih.fatixpaint.core.CrashReporter
import com.fatih.fatixpaint.core.ExportGuard
import com.fatih.fatixpaint.data.ProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class DashboardViewModel(app: Application) : AndroidViewModel(app) {
    private val fx = app as FatiXApp
    private val repo = fx.repository
    val settings = fx.settings

    val projects = repo.projects.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList<ProjectEntity>())
    var message by mutableStateOf<String?>(null)

    val autosaveMs = settings.autosaveMs
    var crashReport by mutableStateOf<String?>(CrashReporter.pending())
        private set

    init {
        viewModelScope.launch { runCatching { repo.recoverOrphans() } }
        if (ExportGuard.interruptedOnLaunch(app)) {
            message = "A previous export was interrupted and discarded. Please export again (delete any empty output file it left)."
        }
    }

    fun dismissCrash() { CrashReporter.clear(); crashReport = null }

    fun saveCrash(uri: Uri) = run {
        val text = crashReport ?: return@run
        withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openOutputStream(uri, "w").use { out ->
                requireNotNull(out) { "Cannot write to the selected location" }
                out.write(text.toByteArray())
            }
        }
        dismissCrash()
        message = "Crash report saved"
    }

    fun setAutosave(ms: Long) { viewModelScope.launch { settings.setAutosaveMs(ms) } }
    suspend fun storageUsed(): Long = repo.storageUsed()
    fun backup(uri: Uri) = run { val n = repo.backupTo(uri); message = "Backed up $n projects" }
    fun restore(uri: Uri) = run { val n = repo.restoreFrom(uri); message = "Restored $n projects (added as new projects)" }

    fun thumbFile(id: String): File = repo.thumbFile(id)

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            try { block() } catch (t: Throwable) { message = t.message ?: "Operation failed" }
        }
    }

    fun create(name: String, w: Int, h: Int, transparent: Boolean, type: String, fps: Int, onCreated: (String) -> Unit) = run {
        onCreated(repo.create(name, type, w, h, transparent, fps))
    }

    fun create3D(name: String, onCreated: (String) -> Unit) = run { onCreated(repo.createScene(name)) }

    fun rename(p: ProjectEntity, name: String) = run { repo.rename(p.id, name) }
    fun duplicate(p: ProjectEntity) = run { repo.duplicate(p.id); message = "Project duplicated" }
    fun delete(p: ProjectEntity) = run { repo.delete(p.id) }
    fun import(uri: Uri) = run { repo.importFrom(uri); message = "Project imported" }
    fun export(p: ProjectEntity, uri: Uri) = run { repo.exportTo(p.id, uri); message = "Project exported" }
    fun setDark(v: Boolean) { viewModelScope.launch { settings.setDarkMode(v) } }
}
