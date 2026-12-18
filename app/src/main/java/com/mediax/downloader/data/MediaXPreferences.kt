package com.mediax.downloader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.mediaXDataStore: DataStore<Preferences> by preferencesDataStore(name = "mediax_prefs")

class MediaXPreferences(private val context: Context) {
    private val keyAdvancedMode = booleanPreferencesKey("is_advanced_mode")

    val isAdvancedMode: Flow<Boolean> = context.mediaXDataStore.data.map { prefs ->
        prefs[keyAdvancedMode] ?: false
    }

    suspend fun setAdvancedMode(enabled: Boolean) {
        context.mediaXDataStore.edit { prefs ->
            prefs[keyAdvancedMode] = enabled
        }
    }
}
