package com.fatih.fatixpaint.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsStore(private val ctx: Context) {
    private val darkKey = booleanPreferencesKey("dark_mode")
    val darkMode: Flow<Boolean> = ctx.dataStore.data.map { it[darkKey] ?: true }
    private val autosaveKey = longPreferencesKey("autosave_ms")
    /** Delay after the last edit before autosaving; 0 = off (still saves on exit). */
    val autosaveMs: Flow<Long> = ctx.dataStore.data.map { it[autosaveKey] ?: 2500L }
    suspend fun setAutosaveMs(v: Long) {
        ctx.dataStore.edit { it[autosaveKey] = v }
    }

    suspend fun setDarkMode(v: Boolean) {
        ctx.dataStore.edit { it[darkKey] = v }
    }
}
