package com.darkkaiser.jeonnamculturemap.data.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.syncPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "culture_sync_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

interface SyncMetadataStore {
    val metadataFlow: Flow<SyncMetadata>
    val policyInfoFlow: Flow<PolicyInfo>
    suspend fun readMetadata(): SyncMetadata
    suspend fun updateMetadata(metadata: SyncMetadata)
    suspend fun updatePolicyInfo(policyInfo: PolicyInfo)
}

@Singleton
class DataStoreSyncMetadataStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val json: Json,
) : SyncMetadataStore {
    private object Keys {
        val VERSION = stringPreferencesKey("version")
        val LAST_SYNCED_AT = longPreferencesKey("last_synced_at")
        val DATA_SOURCE = stringPreferencesKey("data_source")
        val TOTAL_COUNT = intPreferencesKey("total_count")
        val GEOCODED_COUNT = intPreferencesKey("geocoded_count")
        val MANIFEST_ETAG = stringPreferencesKey("manifest_etag")
        val POLICY_INFO_JSON = stringPreferencesKey("policy_info_json")
    }

    private val safeData: Flow<Preferences> = context.syncPrefsDataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    override val metadataFlow: Flow<SyncMetadata> = safeData.map { prefs ->
        SyncMetadata(
            version = prefs[Keys.VERSION].orEmpty(),
            lastSyncedAtMillis = prefs[Keys.LAST_SYNCED_AT] ?: 0L,
            dataSource = prefs[Keys.DATA_SOURCE] ?: "SEED",
            totalCount = prefs[Keys.TOTAL_COUNT] ?: 0,
            geocodedCount = prefs[Keys.GEOCODED_COUNT] ?: 0,
            manifestEtag = prefs[Keys.MANIFEST_ETAG].orEmpty(),
        )
    }

    override val policyInfoFlow: Flow<PolicyInfo> = safeData.map { prefs ->
        val raw = prefs[Keys.POLICY_INFO_JSON]
        if (raw.isNullOrBlank()) {
            PolicyInfo()
        } else {
            runCatching { json.decodeFromString<PolicyInfo>(raw) }.getOrDefault(PolicyInfo())
        }
    }

    override suspend fun readMetadata(): SyncMetadata = metadataFlow.first()

    override suspend fun updateMetadata(metadata: SyncMetadata) {
        context.syncPrefsDataStore.edit { prefs ->
            prefs[Keys.VERSION] = metadata.version
            prefs[Keys.LAST_SYNCED_AT] = metadata.lastSyncedAtMillis
            prefs[Keys.DATA_SOURCE] = metadata.dataSource
            prefs[Keys.TOTAL_COUNT] = metadata.totalCount
            prefs[Keys.GEOCODED_COUNT] = metadata.geocodedCount
            prefs[Keys.MANIFEST_ETAG] = metadata.manifestEtag
        }
    }

    override suspend fun updatePolicyInfo(policyInfo: PolicyInfo) {
        context.syncPrefsDataStore.edit { prefs ->
            prefs[Keys.POLICY_INFO_JSON] = json.encodeToString(policyInfo)
        }
    }
}
