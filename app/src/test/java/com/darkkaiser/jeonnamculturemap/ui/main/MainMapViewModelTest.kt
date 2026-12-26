package com.darkkaiser.jeonnamculturemap.ui.main

import androidx.lifecycle.SavedStateHandle
import com.darkkaiser.jeonnamculturemap.data.preferences.AppPreferences
import com.darkkaiser.jeonnamculturemap.data.sync.SyncMetadata
import com.darkkaiser.jeonnamculturemap.data.sync.SyncProgress
import com.darkkaiser.jeonnamculturemap.data.sync.SyncResult
import com.darkkaiser.jeonnamculturemap.domain.model.AppThemeMode
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.DatasetStats
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.GeoBounds
import com.darkkaiser.jeonnamculturemap.domain.model.LatLngPoint
import com.darkkaiser.jeonnamculturemap.domain.model.MapDisplayMode
import com.darkkaiser.jeonnamculturemap.domain.model.MapVisualStyle
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import com.darkkaiser.jeonnamculturemap.domain.model.SameLocationGroup
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode
import com.darkkaiser.jeonnamculturemap.domain.repository.StoreRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainMapViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeAppPreferences : AppPreferences {
        private val theme = MutableStateFlow(AppThemeMode.SYSTEM)
        private val externalMap = MutableStateFlow(ExternalMapPreference.BOTH)
        private val visualStyle = MutableStateFlow(MapVisualStyle.NORMAL)
        private val cardIssuer = MutableStateFlow(CardIssuerFilter.ALL)
        private val travel = MutableStateFlow(TravelMode.CAR)

        override val themeModeFlow: Flow<AppThemeMode> = theme
        override val externalMapPreferenceFlow: Flow<ExternalMapPreference> = externalMap
        override val mapVisualStyleFlow: Flow<MapVisualStyle> = visualStyle
        override val cardIssuerFilterFlow: Flow<CardIssuerFilter> = cardIssuer
        override val travelModeFlow: Flow<TravelMode> = travel

        override suspend fun setThemeMode(mode: AppThemeMode) { theme.value = mode }
        override suspend fun setExternalMapPreference(pref: ExternalMapPreference) { externalMap.value = pref }
        override suspend fun setMapVisualStyle(style: MapVisualStyle) { visualStyle.value = style }
        override suspend fun setCardIssuerFilter(filter: CardIssuerFilter) { cardIssuer.value = filter }
        override suspend fun setTravelMode(mode: TravelMode) { travel.value = mode }
    }

    private class FakeStoreRepository(
        initialStores: List<Store> = emptyList(),
    ) : StoreRepository {
        val storesFlow = MutableStateFlow(initialStores)
        val bookmarkedIdsFlow = MutableStateFlow<Set<String>>(emptySet())
        var boundsQueryCount = 0
        var boundsCountQueryCount = 0
        var nextSyncResult: SyncResult = SyncResult.SkippedNotConfigured

        override fun observeStoresInBounds(
            bounds: GeoBounds,
            query: String,
            categories: Set<StoreCategory>,
            sigungu: String?,
            cardIssuer: CardIssuerFilter,
            onlyBookmarked: Boolean,
        ): Flow<List<Store>> {
            boundsQueryCount += 1
            return combine(storesFlow, bookmarkedIdsFlow) { stores, bookmarks ->
                stores.map { it.copy(isBookmarked = it.id in bookmarks) }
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
            boundsCountQueryCount += 1
            return combine(storesFlow, bookmarkedIdsFlow) { stores, bookmarks ->
                if (onlyBookmarked) stores.count { it.id in bookmarks } else stores.size
            }
        }

        override fun observeSigunguCounts(
            bounds: GeoBounds,
            query: String,
            categories: Set<StoreCategory>,
            sigungu: String?,
            cardIssuer: CardIssuerFilter,
            onlyBookmarked: Boolean,
        ): Flow<List<SigunguAggregate>> = MutableStateFlow(emptyList())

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
        ): Flow<List<Store>> = storesFlow

        override fun observeUngeocodedCount(
            query: String,
            categories: Set<StoreCategory>,
            sigungu: String?,
            cardIssuer: CardIssuerFilter,
            onlyBookmarked: Boolean,
        ): Flow<Int> = MutableStateFlow(0)

        override fun observeDatasetStats(): Flow<DatasetStats> = MutableStateFlow(DatasetStats())

        override fun observeBookmarkedIds(): Flow<Set<String>> = bookmarkedIdsFlow

        override fun observeStoresByIds(ids: List<String>): Flow<Map<String, Store>> {
            val idSet = ids.toSet()
            return combine(storesFlow, bookmarkedIdsFlow) { stores, bookmarks ->
                stores.filter { it.id in idSet }
                    .associate { it.id to it.copy(isBookmarked = it.id in bookmarks) }
            }
        }

        override fun observeBookmarkedStores(): Flow<List<Store>> =
            combine(storesFlow, bookmarkedIdsFlow) { stores, bookmarks ->
                stores.filter { it.id in bookmarks }.map { it.copy(isBookmarked = true) }
            }

        override fun observeBookmarkCount(): Flow<Int> = bookmarkedIdsFlow.map { it.size }
        override fun observeStoreNotes(): Flow<Map<String, String>> = MutableStateFlow(emptyMap())
        override fun observeRecentSearches(): Flow<List<String>> = MutableStateFlow(emptyList())
        override fun observeSyncMetadata(): Flow<SyncMetadata> = MutableStateFlow(SyncMetadata())
        override fun observePolicyInfo(): Flow<PolicyInfo> = MutableStateFlow(PolicyInfo())

        override suspend fun toggleBookmark(storeId: String): Boolean {
            val next = bookmarkedIdsFlow.value.toMutableSet()
            val added = next.add(storeId)
            if (!added) next.remove(storeId)
            bookmarkedIdsFlow.value = next
            return added
        }

        override suspend fun saveStoreNote(storeId: String, note: String) = Unit
        override suspend fun recordRecentSearch(query: String) = Unit
        override suspend fun deleteRecentSearch(query: String) = Unit
        override suspend fun clearRecentSearches() = Unit
        override suspend fun ensureSeedLoaded(onProgress: (SyncProgress) -> Unit): SyncResult =
            SyncResult.UpToDate("seed-v1")

        override suspend fun syncFromRemote(force: Boolean, onProgress: (SyncProgress) -> Unit): SyncResult =
            nextSyncResult
    }

    private fun sampleStore(
        id: String = "s1",
        name: String = "순천 영화관",
        address: String = "전라남도 순천시 중앙로 1",
    ) = Store(
        id = id,
        name = name,
        category = StoreCategory.CULTURE_ARTS,
        rawCategory = "영화관",
        sigungu = "순천시",
        address = address,
        phone = "061-123-4567",
        supportGwangju = true,
        supportNh = false,
        latitude = 34.9506,
        longitude = 127.4872,
    )

    @Test
    fun `초기 지도 영역 수신 전에는 storesInBounds DB 쿼리를 실행하지 않는다`() = runTest(testDispatcher) {
        val repo = FakeStoreRepository(listOf(sampleStore()))
        val vm = MainMapViewModel(repo, FakeAppPreferences(), SavedStateHandle(), testDispatcher)

        val collectJob = launch { vm.storesInBounds.collect {} }
        advanceTimeBy(500)
        assertEquals(0, repo.boundsQueryCount)
        assertTrue(vm.storesInBounds.value.isEmpty())

        vm.onCameraIdle(
            bounds = GeoBounds(34.9, 35.0, 127.4, 127.5),
            zoom = 14.0,
            center = LatLngPoint(34.95, 127.48),
        )
        advanceTimeBy(300)
        assertEquals(1, repo.boundsQueryCount)
        assertEquals(1, vm.storesInBounds.value.size)

        collectJob.cancel()
    }

    @Test
    fun `즐겨찾기 토글과 원격 동기화 갱신이 previewStore와 selectedStore와 건물 그룹에 자동 반영된다`() = runTest(testDispatcher) {
        val initial = sampleStore(id = "s1", name = "순천 영화관", address = "구주소")
        val repo = FakeStoreRepository(listOf(initial))
        val vm = MainMapViewModel(repo, FakeAppPreferences(), SavedStateHandle(), testDispatcher)

        val jobs = listOf(
            launch { vm.previewStore.collect {} },
            launch { vm.selectedStore.collect {} },
            launch { vm.selectedBuildingGroup.collect {} },
        )

        vm.selectStore(initial)
        vm.selectBuildingGroup(SameLocationGroup("k1", 34.9506, 127.4872, listOf(initial)))
        advanceUntilIdle()

        assertFalse(vm.selectedStore.value!!.isBookmarked)
        assertFalse(vm.previewStore.value!!.isBookmarked)
        assertFalse(vm.selectedBuildingGroup.value!!.stores.first().isBookmarked)

        vm.toggleBookmark("s1")
        advanceUntilIdle()

        assertTrue(vm.selectedStore.value!!.isBookmarked)
        assertTrue(vm.previewStore.value!!.isBookmarked)
        assertTrue(vm.selectedBuildingGroup.value!!.stores.first().isBookmarked)

        // 원격 동기화로 매장 주소가 갱신되면 열려 있는 선택 상태에도 반영
        repo.storesFlow.value = listOf(initial.copy(address = "신규 도로명 주소"))
        advanceUntilIdle()

        assertEquals("신규 도로명 주소", vm.selectedStore.value!!.address)
        assertEquals("신규 도로명 주소", vm.previewStore.value!!.address)
        assertEquals("신규 도로명 주소", vm.selectedBuildingGroup.value!!.stores.first().address)

        jobs.forEach { it.cancel() }
    }

    @Test
    fun `고흥군 해남군 완도군 진도군 신안군 선택 시 시군 배지 상한을 넘는 줌 레벨로 이동 명령을 생성한다`() = runTest(testDispatcher) {
        val repo = FakeStoreRepository()
        val vm = MainMapViewModel(repo, FakeAppPreferences(), SavedStateHandle(), testDispatcher)
        advanceUntilIdle()

        for (county in listOf("고흥군", "해남군", "완도군", "진도군", "신안군")) {
            vm.selectSigungu(county)
            val cmd = vm.pendingCameraCommand.value
            assertNotNull("$county 카메라 이동 명령 누락", cmd)
            assertTrue("$county 줌(${cmd!!.zoom})은 12.0 이상이어야 함", cmd.zoom >= 12.0)
        }
    }

    @Test
    fun `광역 시군 배지 줌에서는 목록 시트가 닫혀 있을 때 전체 행 쿼리를 생략하고 건수만 조회한다`() = runTest(testDispatcher) {
        val repo = FakeStoreRepository(
            listOf(
                sampleStore(id = "s1", name = "순천 영화관"),
                sampleStore(id = "s2", name = "여수 서점"),
            ),
        )
        val vm = MainMapViewModel(repo, FakeAppPreferences(), SavedStateHandle(), testDispatcher)

        val jobs = listOf(
            launch { vm.storesInBounds.collect {} },
            launch { vm.visibleStoreCount.collect {} },
            launch { vm.displayMode.collect {} },
        )

        // 1) 광역 줌(10.0) 진입: 전체 매장 쿼리 0회, 경량 COUNT 쿼리 1회
        vm.onCameraIdle(
            bounds = GeoBounds.JEONNAM_DEFAULT,
            zoom = 10.0,
            center = LatLngPoint(34.8161, 126.4629),
        )
        advanceTimeBy(300)

        assertEquals(MapDisplayMode.SIGUNGU_BADGE, vm.displayMode.value)
        assertEquals(0, repo.boundsQueryCount)
        assertEquals(1, repo.boundsCountQueryCount)
        assertEquals(2, vm.visibleStoreCount.value)
        assertTrue(vm.storesInBounds.value.isEmpty())

        // 2) 목록 시트 열기: 그때 비로소 전체 매장 쿼리 실행
        vm.setListSheetOpen(true)
        advanceUntilIdle()

        assertEquals(1, repo.boundsQueryCount)
        assertEquals(2, vm.storesInBounds.value.size)
        assertEquals(2, vm.visibleStoreCount.value)

        // 3) 목록 시트 닫기: storesInBounds 메모리 해제 및 건수 유지
        vm.setListSheetOpen(false)
        advanceUntilIdle()

        assertTrue(vm.storesInBounds.value.isEmpty())
        assertEquals(2, vm.visibleStoreCount.value)

        // 4) 줌인(14.0): 전체 매장 쿼리 실행, 경량 COUNT 쿼리는 추가로 실행하지 않음
        val countQueriesBeforeZoomIn = repo.boundsCountQueryCount
        vm.onCameraIdle(
            bounds = GeoBounds(34.9, 35.0, 127.4, 127.5),
            zoom = 14.0,
            center = LatLngPoint(34.95, 127.48),
        )
        advanceTimeBy(300)

        assertEquals(2, repo.boundsQueryCount)
        assertEquals(countQueriesBeforeZoomIn, repo.boundsCountQueryCount)
        assertEquals(2, vm.storesInBounds.value.size)
        assertEquals(2, vm.visibleStoreCount.value)

        jobs.forEach { it.cancel() }
    }
}
