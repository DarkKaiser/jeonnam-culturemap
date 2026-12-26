package com.darkkaiser.jeonnamculturemap.data.repository

import com.darkkaiser.jeonnamculturemap.data.local.dao.StoreDao
import com.darkkaiser.jeonnamculturemap.data.local.dao.UserActivityDao
import com.darkkaiser.jeonnamculturemap.data.local.entity.RecentSearchEntity
import com.darkkaiser.jeonnamculturemap.data.local.entity.StoreEntity
import com.darkkaiser.jeonnamculturemap.data.local.entity.StoreNoteEntity
import com.darkkaiser.jeonnamculturemap.data.sync.StoreSyncManager
import com.darkkaiser.jeonnamculturemap.data.sync.SyncMetadata
import com.darkkaiser.jeonnamculturemap.data.sync.SyncProgress
import com.darkkaiser.jeonnamculturemap.data.sync.SyncResult
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.DatasetStats
import com.darkkaiser.jeonnamculturemap.domain.model.GeoBounds
import com.darkkaiser.jeonnamculturemap.domain.model.JeonnamSigungu
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.domain.repository.StoreRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class StoreRepositoryImpl @Inject constructor(
    private val storeDao: StoreDao,
    private val userActivityDao: UserActivityDao,
    private val syncManager: StoreSyncManager,
) : StoreRepository {

    private fun prepareCategoryParams(categories: Set<StoreCategory>): Pair<Int, List<String>> {
        return if (categories.isEmpty()) 0 to NONE_PLACEHOLDER else 1 to categories.map { it.code }
    }

    private fun prepareBookmarkIds(ids: List<String>): List<String> =
        if (ids.isEmpty()) NONE_PLACEHOLDER else ids

    override fun observeStoresInBounds(
        bounds: GeoBounds,
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<List<Store>> {
        val escapedQuery = StoreEntity.escapeLikeToken(query)
        val (hasCat, catCodes) = prepareCategoryParams(categories)
        if (!onlyBookmarked) {
            return combine(
                storeDao.observeStoresInBounds(
                    minLat = bounds.minLat,
                    maxLat = bounds.maxLat,
                    minLng = bounds.minLng,
                    maxLng = bounds.maxLng,
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 0,
                    bookmarkedIds = NONE_PLACEHOLDER,
                ),
                userActivityDao.observeBookmarkedIds(),
            ) { entities, bookmarkIds ->
                val bookmarkSet = bookmarkIds.toHashSet()
                entities.map { it.toDomain(isBookmarked = it.id in bookmarkSet) }
            }
        }
        return userActivityDao.observeBookmarkedIds().flatMapLatest { bookmarkIds ->
            if (bookmarkIds.isEmpty()) {
                flowOf(emptyList())
            } else if (bookmarkIds.size <= SQL_BIND_CHUNK_SIZE) {
                storeDao.observeStoresInBounds(
                    minLat = bounds.minLat,
                    maxLat = bounds.maxLat,
                    minLng = bounds.minLng,
                    maxLng = bounds.maxLng,
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 1,
                    bookmarkedIds = prepareBookmarkIds(bookmarkIds),
                ).map { list -> list.map { it.toDomain(isBookmarked = true) } }
            } else {
                val bookmarkSet = bookmarkIds.toHashSet()
                storeDao.observeStoresInBounds(
                    minLat = bounds.minLat,
                    maxLat = bounds.maxLat,
                    minLng = bounds.minLng,
                    maxLng = bounds.maxLng,
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 0,
                    bookmarkedIds = NONE_PLACEHOLDER,
                ).map { list ->
                    list.asSequence()
                        .filter { it.id in bookmarkSet }
                        .map { it.toDomain(isBookmarked = true) }
                        .toList()
                }
            }
        }
    }

    override fun observeStoreCountInBounds(
        bounds: GeoBounds,
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<Int> {
        val escapedQuery = StoreEntity.escapeLikeToken(query)
        val (hasCat, catCodes) = prepareCategoryParams(categories)
        if (!onlyBookmarked) {
            return storeDao.observeStoreCountInBounds(
                minLat = bounds.minLat,
                maxLat = bounds.maxLat,
                minLng = bounds.minLng,
                maxLng = bounds.maxLng,
                normalizedQuery = escapedQuery,
                hasCategoryFilter = hasCat,
                categories = catCodes,
                sigungu = sigungu,
                cardIssuerCode = cardIssuer.code,
                onlyBookmarked = 0,
                bookmarkedIds = NONE_PLACEHOLDER,
            )
        }
        return userActivityDao.observeBookmarkedIds().flatMapLatest { bookmarkIds ->
            if (bookmarkIds.isEmpty()) {
                flowOf(0)
            } else if (bookmarkIds.size <= SQL_BIND_CHUNK_SIZE) {
                storeDao.observeStoreCountInBounds(
                    minLat = bounds.minLat,
                    maxLat = bounds.maxLat,
                    minLng = bounds.minLng,
                    maxLng = bounds.maxLng,
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 1,
                    bookmarkedIds = prepareBookmarkIds(bookmarkIds),
                )
            } else {
                val chunkFlows = bookmarkIds.chunked(SQL_BIND_CHUNK_SIZE).map { chunk ->
                    storeDao.observeStoreCountInBounds(
                        minLat = bounds.minLat,
                        maxLat = bounds.maxLat,
                        minLng = bounds.minLng,
                        maxLng = bounds.maxLng,
                        normalizedQuery = escapedQuery,
                        hasCategoryFilter = hasCat,
                        categories = catCodes,
                        sigungu = sigungu,
                        cardIssuerCode = cardIssuer.code,
                        onlyBookmarked = 1,
                        bookmarkedIds = chunk,
                    )
                }
                combine(chunkFlows) { counts -> counts.sum() }
            }
        }
    }

    override fun observeSigunguCounts(
        bounds: GeoBounds,
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<List<SigunguAggregate>> {
        val escapedQuery = StoreEntity.escapeLikeToken(query)
        val (hasCat, catCodes) = prepareCategoryParams(categories)
        if (!onlyBookmarked) {
            return storeDao.observeSigunguCounts(
                minLat = bounds.minLat,
                maxLat = bounds.maxLat,
                minLng = bounds.minLng,
                maxLng = bounds.maxLng,
                normalizedQuery = escapedQuery,
                hasCategoryFilter = hasCat,
                categories = catCodes,
                sigungu = sigungu,
                cardIssuerCode = cardIssuer.code,
                onlyBookmarked = 0,
                bookmarkedIds = NONE_PLACEHOLDER,
            ).map(::toSigunguAggregates)
        }
        return userActivityDao.observeBookmarkedIds().flatMapLatest { bookmarkIds ->
            if (bookmarkIds.isEmpty()) {
                flowOf(emptyList())
            } else if (bookmarkIds.size <= SQL_BIND_CHUNK_SIZE) {
                storeDao.observeSigunguCounts(
                    minLat = bounds.minLat,
                    maxLat = bounds.maxLat,
                    minLng = bounds.minLng,
                    maxLng = bounds.maxLng,
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 1,
                    bookmarkedIds = prepareBookmarkIds(bookmarkIds),
                ).map(::toSigunguAggregates)
            } else {
                val chunkFlows = bookmarkIds.chunked(SQL_BIND_CHUNK_SIZE).map { chunk ->
                    storeDao.observeSigunguCounts(
                        minLat = bounds.minLat,
                        maxLat = bounds.maxLat,
                        minLng = bounds.minLng,
                        maxLng = bounds.maxLng,
                        normalizedQuery = escapedQuery,
                        hasCategoryFilter = hasCat,
                        categories = catCodes,
                        sigungu = sigungu,
                        cardIssuerCode = cardIssuer.code,
                        onlyBookmarked = 1,
                        bookmarkedIds = chunk,
                    )
                }
                combine(chunkFlows) { chunkResults ->
                    val mergedCounts = LinkedHashMap<String, Int>()
                    for (rows in chunkResults) {
                        for (row in rows) {
                            mergedCounts[row.sigungu] = (mergedCounts[row.sigungu] ?: 0) + row.count
                        }
                    }
                    mergedCounts.entries
                        .sortedByDescending { it.value }
                        .mapNotNull { (sg, count) ->
                            val region = JeonnamSigungu.findByName(sg) ?: return@mapNotNull null
                            val lat = region.centerLat ?: return@mapNotNull null
                            val lng = region.centerLng ?: return@mapNotNull null
                            SigunguAggregate(sg, count, lat, lng)
                        }
                }
            }
        }
    }

    private fun toSigunguAggregates(
        rows: List<com.darkkaiser.jeonnamculturemap.data.local.dao.SigunguCountRow>,
    ): List<SigunguAggregate> = rows.mapNotNull { row ->
        val region = JeonnamSigungu.findByName(row.sigungu) ?: return@mapNotNull null
        val lat = region.centerLat ?: return@mapNotNull null
        val lng = region.centerLng ?: return@mapNotNull null
        SigunguAggregate(row.sigungu, row.count, lat, lng)
    }

    override fun searchAllStores(
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
        limit: Int,
        sortByDistance: Boolean,
        userLat: Double?,
        userLng: Double?,
        onlyUngeocoded: Boolean,
    ): Flow<List<Store>> {
        val escapedQuery = StoreEntity.escapeLikeToken(query)
        val (hasCat, catCodes) = prepareCategoryParams(categories)
        val cosLatSq = if (userLat != null) {
            val c = cos(Math.toRadians(userLat))
            c * c
        } else {
            0.6742
        }
        if (!onlyBookmarked) {
            return combine(
                storeDao.searchAllStores(
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 0,
                    bookmarkedIds = NONE_PLACEHOLDER,
                    limit = limit,
                    sortByDistance = if (sortByDistance) 1 else 0,
                    userLat = userLat,
                    userLng = userLng,
                    cosLatSq = cosLatSq,
                    onlyUngeocoded = if (onlyUngeocoded) 1 else 0,
                ),
                userActivityDao.observeBookmarkedIds(),
            ) { entities, bookmarkIds ->
                val bookmarkSet = bookmarkIds.toHashSet()
                entities.map { it.toDomain(isBookmarked = it.id in bookmarkSet) }
            }
        }
        return userActivityDao.observeBookmarkedIds().flatMapLatest { bookmarkIds ->
            if (bookmarkIds.isEmpty()) {
                flowOf(emptyList())
            } else if (bookmarkIds.size <= SQL_BIND_CHUNK_SIZE) {
                storeDao.searchAllStores(
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 1,
                    bookmarkedIds = prepareBookmarkIds(bookmarkIds),
                    limit = limit,
                    sortByDistance = if (sortByDistance) 1 else 0,
                    userLat = userLat,
                    userLng = userLng,
                    cosLatSq = cosLatSq,
                    onlyUngeocoded = if (onlyUngeocoded) 1 else 0,
                ).map { list -> list.map { it.toDomain(isBookmarked = true) } }
            } else {
                val bookmarkSet = bookmarkIds.toHashSet()
                storeDao.searchAllStores(
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 0,
                    bookmarkedIds = NONE_PLACEHOLDER,
                    limit = Int.MAX_VALUE,
                    sortByDistance = if (sortByDistance) 1 else 0,
                    userLat = userLat,
                    userLng = userLng,
                    cosLatSq = cosLatSq,
                    onlyUngeocoded = if (onlyUngeocoded) 1 else 0,
                ).map { list ->
                    list.asSequence()
                        .filter { it.id in bookmarkSet }
                        .take(limit)
                        .map { it.toDomain(isBookmarked = true) }
                        .toList()
                }
            }
        }
    }

    override fun observeUngeocodedCount(
        query: String,
        categories: Set<StoreCategory>,
        sigungu: String?,
        cardIssuer: CardIssuerFilter,
        onlyBookmarked: Boolean,
    ): Flow<Int> {
        val escapedQuery = StoreEntity.escapeLikeToken(query)
        val (hasCat, catCodes) = prepareCategoryParams(categories)
        if (!onlyBookmarked) {
            return storeDao.observeUngeocodedCount(
                normalizedQuery = escapedQuery,
                hasCategoryFilter = hasCat,
                categories = catCodes,
                sigungu = sigungu,
                cardIssuerCode = cardIssuer.code,
                onlyBookmarked = 0,
                bookmarkedIds = NONE_PLACEHOLDER,
            )
        }
        return userActivityDao.observeBookmarkedIds().flatMapLatest { bookmarkIds ->
            if (bookmarkIds.isEmpty()) {
                flowOf(0)
            } else if (bookmarkIds.size <= SQL_BIND_CHUNK_SIZE) {
                storeDao.observeUngeocodedCount(
                    normalizedQuery = escapedQuery,
                    hasCategoryFilter = hasCat,
                    categories = catCodes,
                    sigungu = sigungu,
                    cardIssuerCode = cardIssuer.code,
                    onlyBookmarked = 1,
                    bookmarkedIds = prepareBookmarkIds(bookmarkIds),
                )
            } else {
                val chunkFlows = bookmarkIds.chunked(SQL_BIND_CHUNK_SIZE).map { chunk ->
                    storeDao.observeUngeocodedCount(
                        normalizedQuery = escapedQuery,
                        hasCategoryFilter = hasCat,
                        categories = catCodes,
                        sigungu = sigungu,
                        cardIssuerCode = cardIssuer.code,
                        onlyBookmarked = 1,
                        bookmarkedIds = chunk,
                    )
                }
                combine(chunkFlows) { counts -> counts.sum() }
            }
        }
    }

    override fun observeDatasetStats(): Flow<DatasetStats> =
        storeDao.observeStoreStats().map { row ->
            DatasetStats(
                totalCount = row.totalCount,
                geocodedCount = row.geocodedCount,
                ungeocodedCount = (row.totalCount - row.geocodedCount).coerceAtLeast(0),
            )
        }

    override fun observeBookmarkedIds(): Flow<Set<String>> =
        userActivityDao.observeBookmarkedIds().map { it.toHashSet() }

    override fun observeStoresByIds(ids: List<String>): Flow<Map<String, Store>> {
        val uniqueIds = ids.distinct()
        if (uniqueIds.isEmpty()) return flowOf(emptyMap())
        val entitiesFlow: Flow<List<StoreEntity>> = if (uniqueIds.size <= SQL_BIND_CHUNK_SIZE) {
            storeDao.observeStoresByIds(uniqueIds)
        } else {
            val chunkFlows = uniqueIds.chunked(SQL_BIND_CHUNK_SIZE).map { chunk ->
                storeDao.observeStoresByIds(chunk)
            }
            combine(chunkFlows) { chunkLists -> chunkLists.flatMap { it } }
        }
        return combine(entitiesFlow, userActivityDao.observeBookmarkedIds()) { entities, bookmarkIds ->
            val bookmarkSet = bookmarkIds.toHashSet()
            entities.associate { entity ->
                entity.id to entity.toDomain(isBookmarked = entity.id in bookmarkSet)
            }
        }
    }

    override fun observeBookmarkedStores(): Flow<List<Store>> =
        userActivityDao.observeBookmarkedIds().flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyList())
            } else if (ids.size <= SQL_BIND_CHUNK_SIZE) {
                storeDao.observeStoresByIds(ids).map { entities ->
                    val byId = entities.associateBy { it.id }
                    ids.mapNotNull { byId[it]?.toDomain(isBookmarked = true) }
                }
            } else {
                val chunkFlows = ids.chunked(SQL_BIND_CHUNK_SIZE).map { chunk ->
                    storeDao.observeStoresByIds(chunk)
                }
                combine(chunkFlows) { chunkLists ->
                    val byId = HashMap<String, StoreEntity>(ids.size)
                    for (entities in chunkLists) {
                        for (entity in entities) {
                            byId[entity.id] = entity
                        }
                    }
                    ids.mapNotNull { byId[it]?.toDomain(isBookmarked = true) }
                }
            }
        }

    override fun observeBookmarkCount(): Flow<Int> = userActivityDao.observeBookmarkCount()

    override fun observeStoreNotes(): Flow<Map<String, String>> =
        userActivityDao.observeAllNotes().map { list -> list.associate { it.storeId to it.note } }

    override fun observeRecentSearches(): Flow<List<String>> = userActivityDao.observeRecentSearches()

    override fun observeSyncMetadata(): Flow<SyncMetadata> = syncManager.syncMetadata

    override fun observePolicyInfo(): Flow<PolicyInfo> = syncManager.policyInfo

    override suspend fun toggleBookmark(storeId: String): Boolean =
        userActivityDao.toggleBookmark(storeId)

    override suspend fun saveStoreNote(storeId: String, note: String) {
        val trimmed = note.trim()
        if (trimmed.isEmpty()) {
            userActivityDao.deleteNote(storeId)
        } else {
            userActivityDao.upsertNote(StoreNoteEntity(storeId, trimmed))
        }
    }

    override suspend fun recordRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length >= 2) {
            userActivityDao.insertRecentSearch(RecentSearchEntity(trimmed))
        }
    }

    override suspend fun deleteRecentSearch(query: String) {
        userActivityDao.deleteRecentSearch(query)
    }

    override suspend fun clearRecentSearches() {
        userActivityDao.clearRecentSearches()
    }

    override suspend fun ensureSeedLoaded(onProgress: (SyncProgress) -> Unit): SyncResult =
        syncManager.ensureSeedLoaded(onProgress)

    override suspend fun syncFromRemote(force: Boolean, onProgress: (SyncProgress) -> Unit): SyncResult =
        syncManager.syncFromRemote(force, onProgress)

    companion object {
        private val NONE_PLACEHOLDER = listOf("_NONE_")
        private const val SQL_BIND_CHUNK_SIZE = 900
    }
}
