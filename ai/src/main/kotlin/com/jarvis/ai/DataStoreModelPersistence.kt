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

class DataStoreModelPersistence(private val context: Context) : ModelPersistence {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val keyModels = stringPreferencesKey("managed_models_json")
    private val keyLastDiscovery = longPreferencesKey("last_discovery_ms")

    override suspend fun loadModels(): List<ManagedModel> {
        val raw = context.modelRegistryDataStore.data.first()[keyModels] ?: return emptyList()
        return runCatching { json.decodeFromString<List<ManagedModel>>(raw) }.getOrDefault(emptyList())
    }

    override suspend fun saveModels(models: List<ManagedModel>) {
        val encoded = json.encodeToString(models)
        context.modelRegistryDataStore.edit { it[keyModels] = encoded }
    }

    override suspend fun loadLastDiscoveryMs(): Long {
        return context.modelRegistryDataStore.data.first()[keyLastDiscovery] ?: 0L
    }

    override suspend fun saveLastDiscoveryMs(timestampMs: Long) {
        context.modelRegistryDataStore.edit { it[keyLastDiscovery] = timestampMs }
    }
}
