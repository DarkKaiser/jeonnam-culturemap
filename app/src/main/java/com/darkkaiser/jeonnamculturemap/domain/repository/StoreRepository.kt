package com.darkkaiser.jeonnamculturemap.domain.repository

import com.darkkaiser.jeonnamculturemap.data.sync.SyncMetadata
import com.darkkaiser.jeonnamculturemap.data.sync.SyncProgress
import com.darkkaiser.jeonnamculturemap.data.sync.SyncResult
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.DatasetStats
import com.darkkaiser.jeonnamculturemap.domain.model.GeoBounds
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import kotlinx.coroutines.flow.Flow

interface StoreRepository {
    fun observeStoresInBounds(
        bounds: GeoBounds,
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<List<Store>>

    fun observeStoreCountInBounds(
        bounds: GeoBounds,
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<Int>

    fun observeSigunguCounts(
        bounds: GeoBounds,
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<List<SigunguAggregate>>

    fun searchAllStores(
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
        limit: Int = 200,
        sortByDistance: Boolean = false,
        userLat: Double? = null,
        userLng: Double? = null,
        onlyUngeocoded: Boolean = false,
    ): Flow<List<Store>>

    fun observeUngeocodedCount(
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<Int>

    fun observeDatasetStats(): Flow<DatasetStats>
    fun observeBookmarkedIds(): Flow<Set<String>>
    fun observeStoresByIds(ids: List<String>): Flow<Map<String, Store>>
    fun observeBookmarkedStores(): Flow<List<Store>>
    fun observeBookmarkCount(): Flow<Int>
    fun observeStoreNotes(): Flow<Map<String, String>>
    fun observeRecentSearches(): Flow<List<String>>
    fun observeSyncMetadata(): Flow<SyncMetadata>
    fun observePolicyInfo(): Flow<PolicyInfo>

    suspend fun toggleBookmark(storeId: String): Boolean
    suspend fun saveStoreNote(storeId: String, note: String)
    suspend fun recordRecentSearch(query: String)
    suspend fun deleteRecentSearch(query: String)
    suspend fun clearRecentSearches()

    suspend fun ensureSeedLoaded(onProgress: (SyncProgress) -> Unit = {}): SyncResult
    suspend fun syncFromRemote(force: Boolean = false, onProgress: (SyncProgress) -> Unit = {}): SyncResult
}
