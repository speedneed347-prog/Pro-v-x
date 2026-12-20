package com.mediax.downloader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mediax.downloader.domain.ExecutionRuntimeMode
import com.mediax.downloader.domain.LockLayer
import com.mediax.downloader.domain.LockType
import com.mediax.downloader.domain.SecurityHashHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.mediaXDataStore: DataStore<Preferences> by preferencesDataStore(name = "mediax_prefs")

data class StoredLockMetadata(
    val primaryLockType: LockType = LockType.NONE,
    val hiddenLockType: LockType = LockType.NONE
)

class MediaXPreferences(private val context: Context) {
    private val keyAdvancedMode = booleanPreferencesKey("is_advanced_mode")
    private val keyExecutionRuntime = stringPreferencesKey("execution_runtime_mode")

    private val keyPrimaryType = stringPreferencesKey("lock_primary_type")
    private val keyPrimarySalt = stringPreferencesKey("lock_primary_salt")
    private val keyPrimaryHash = stringPreferencesKey("lock_primary_hash")

    private val keyHiddenType = stringPreferencesKey("lock_hidden_type")
    private val keyHiddenSalt = stringPreferencesKey("lock_hidden_salt")
    private val keyHiddenHash = stringPreferencesKey("lock_hidden_hash")

    val isAdvancedMode: Flow<Boolean> = context.mediaXDataStore.data.map { prefs ->
        prefs[keyAdvancedMode] ?: false
    }

    val executionRuntimeMode: Flow<ExecutionRuntimeMode> = context.mediaXDataStore.data.map { prefs ->
        val raw = prefs[keyExecutionRuntime] ?: ExecutionRuntimeMode.TERMUX.name
        runCatching { ExecutionRuntimeMode.valueOf(raw) }.getOrDefault(ExecutionRuntimeMode.TERMUX)
    }

    val lockMetadata: Flow<StoredLockMetadata> = context.mediaXDataStore.data.map { prefs ->
        val pType = runCatching { LockType.valueOf(prefs[keyPrimaryType] ?: LockType.NONE.name) }
            .getOrDefault(LockType.NONE)
        val hType = runCatching { LockType.valueOf(prefs[keyHiddenType] ?: LockType.NONE.name) }
            .getOrDefault(LockType.NONE)
        StoredLockMetadata(
            primaryLockType = if (prefs[keyPrimaryHash].isNullOrBlank()) LockType.NONE else pType,
            hiddenLockType = if (prefs[keyHiddenHash].isNullOrBlank()) LockType.NONE else hType
        )
    }

    suspend fun setAdvancedMode(enabled: Boolean) {
        context.mediaXDataStore.edit { prefs ->
            prefs[keyAdvancedMode] = enabled
        }
    }

    suspend fun setExecutionRuntimeMode(mode: ExecutionRuntimeMode) {
        context.mediaXDataStore.edit { prefs ->
            prefs[keyExecutionRuntime] = mode.name
        }
    }

    suspend fun saveLockCredential(layer: LockLayer, type: LockType, secret: String) {
        val salt = SecurityHashHelper.generateSaltBase64()
        val hash = SecurityHashHelper.hashSecret(secret, salt)
        context.mediaXDataStore.edit { prefs ->
            when (layer) {
                LockLayer.PRIMARY -> {
                    prefs[keyPrimaryType] = type.name
                    prefs[keyPrimarySalt] = salt
                    prefs[keyPrimaryHash] = hash
                }
                LockLayer.HIDDEN_VAULT -> {
                    prefs[keyHiddenType] = type.name
                    prefs[keyHiddenSalt] = salt
                    prefs[keyHiddenHash] = hash
                }
            }
        }
    }

    suspend fun clearLockCredential(layer: LockLayer) {
        context.mediaXDataStore.edit { prefs ->
            when (layer) {
                LockLayer.PRIMARY -> {
                    prefs.remove(keyPrimaryType)
                    prefs.remove(keyPrimarySalt)
                    prefs.remove(keyPrimaryHash)
                    prefs.remove(keyHiddenType)
                    prefs.remove(keyHiddenSalt)
                    prefs.remove(keyHiddenHash)
                }
                LockLayer.HIDDEN_VAULT -> {
                    prefs.remove(keyHiddenType)
                    prefs.remove(keyHiddenSalt)
                    prefs.remove(keyHiddenHash)
                }
            }
        }
    }

    suspend fun verifyLockCredential(layer: LockLayer, secret: String): Boolean {
        val prefs = context.mediaXDataStore.data.first()
        val (saltKey, hashKey) = when (layer) {
            LockLayer.PRIMARY -> keyPrimarySalt to keyPrimaryHash
            LockLayer.HIDDEN_VAULT -> {
                val hasHidden = !prefs[keyHiddenHash].isNullOrBlank()
                if (hasHidden) keyHiddenSalt to keyHiddenHash else keyPrimarySalt to keyPrimaryHash
            }
        }
        val salt = prefs[saltKey] ?: return false
        val hash = prefs[hashKey] ?: return false
        return SecurityHashHelper.verifySecret(secret, salt, hash)
    }
}
