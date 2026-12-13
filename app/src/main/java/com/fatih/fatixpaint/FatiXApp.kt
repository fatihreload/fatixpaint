package com.fatih.fatixpaint

import android.app.Application
import androidx.room.Room
import com.fatih.fatixpaint.core.CrashReporter
import com.fatih.fatixpaint.core.MemoryPressure
import com.fatih.fatixpaint.data.AppDatabase
import com.fatih.fatixpaint.data.ProjectRepository
import com.fatih.fatixpaint.data.SettingsStore

class FatiXApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        MemoryPressure.notify(level)
    }

    val database by lazy { Room.databaseBuilder(this, AppDatabase::class.java, "fatixpaint.db").build() }
    val repository by lazy { ProjectRepository(this, database.projectDao()) }
    val settings by lazy { SettingsStore(this) }
}
