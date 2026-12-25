package com.jarvis.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.modelRegistryDataStore: DataStore<Preferences> by preferencesDataStore(name = "jarvis_model_registry")

class DataStoreModelPersistence(context: Context) : ModelPersistence {

    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val keyModels = stringPreferencesKey("managed_models_json")
    private val keyLastDiscovery = longPreferencesKey("last_discovery_ms")

    override suspend fun loadModels(): List<ManagedModel> {
        return runCatching {
            val raw = appContext.modelRegistryDataStore.data.first()[keyModels] ?: return emptyList()
            json.decodeFromString<List<ManagedModel>>(raw)
        }.getOrDefault(emptyList())
    }

    override suspend fun saveModels(models: List<ManagedModel>) {
        runCatching {
            val encoded = json.encodeToString(models)
            appContext.modelRegistryDataStore.edit { it[keyModels] = encoded }
        }
    }

    override suspend fun loadLastDiscoveryMs(): Long {
        return runCatching {
            appContext.modelRegistryDataStore.data.first()[keyLastDiscovery] ?: 0L
        }.getOrDefault(0L)
    }

    override suspend fun saveLastDiscoveryMs(timestampMs: Long) {
        runCatching {
            appContext.modelRegistryDataStore.edit { it[keyLastDiscovery] = timestampMs }
        }
    }
}
