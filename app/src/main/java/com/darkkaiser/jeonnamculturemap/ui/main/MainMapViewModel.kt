package com.darkkaiser.jeonnamculturemap.ui.main

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkkaiser.jeonnamculturemap.data.preferences.AppPreferences
import com.darkkaiser.jeonnamculturemap.data.sync.SyncMetadata
import com.darkkaiser.jeonnamculturemap.data.sync.SyncProgress
import com.darkkaiser.jeonnamculturemap.data.sync.SyncResult
import com.darkkaiser.jeonnamculturemap.data.sync.SyncStage
import com.darkkaiser.jeonnamculturemap.di.DefaultDispatcher
import com.darkkaiser.jeonnamculturemap.domain.model.AppThemeMode
import com.darkkaiser.jeonnamculturemap.domain.model.BookmarkSortOption
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.DatasetStats
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.GeoBounds
import com.darkkaiser.jeonnamculturemap.domain.model.JeonnamSigungu
import com.darkkaiser.jeonnamculturemap.domain.model.LatLngPoint
import com.darkkaiser.jeonnamculturemap.domain.model.MapDisplayMode
import com.darkkaiser.jeonnamculturemap.domain.model.MapVisualStyle
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import com.darkkaiser.jeonnamculturemap.domain.model.SameLocationGroup
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.SortOption
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode
import com.darkkaiser.jeonnamculturemap.domain.repository.StoreRepository
import com.darkkaiser.jeonnamculturemap.domain.util.ClusterItem
import com.darkkaiser.jeonnamculturemap.domain.util.DistanceCalculator
import com.darkkaiser.jeonnamculturemap.domain.util.StoreClusterer
import com.darkkaiser.jeonnamculturemap.domain.util.ZoomDisplayPolicy
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

data class CameraMoveCommand(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
)

data class CameraPositionState(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
)

data class ZoomStepCommand(
    val id: Long,
    val delta: Int,
)

private data class CameraViewport(
    val bounds: GeoBounds,
    val zoom: Double,
)

private data class MapFilterState(
    val bounds: GeoBounds?,
    val zoom: Double,
    val query: String,
    val categories: Set<StoreCategory>,
    val sigungu: String?,
    val cardIssuer: CardIssuerFilter,
    val onlyBookmarked: Boolean,
)

private data class RegionFilterState(
    val query: String,
    val categories: Set<StoreCategory>,
    val sigungu: String?,
    val cardIssuer: CardIssuerFilter,
    val onlyBookmarked: Boolean,
)

private sealed interface BoundsListState {
    data object Skipped : BoundsListState
    data object Loading : BoundsListState
    data class Loaded(val stores: List<Store>) : BoundsListState
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class MainMapViewModel @Inject constructor(
    private val repository: StoreRepository,
    private val prefs: AppPreferences,
    private val savedStateHandle: SavedStateHandle,
    @param:DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val commandIdGen = AtomicLong(1L)

    private val _isInitialReady = MutableStateFlow(false)
    val isInitialReady: StateFlow<Boolean> = _isInitialReady.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _isManualSyncing = MutableStateFlow(false)
    val isManualSyncing: StateFlow<Boolean> = _isManualSyncing.asStateFlow()

    private val _syncProgress = MutableStateFlow(SyncProgress())
    val syncProgress: StateFlow<SyncProgress> = _syncProgress.asStateFlow()

    private val _syncStatusMessage = MutableStateFlow<String?>(null)
    val syncStatusMessage: StateFlow<String?> = _syncStatusMessage.asStateFlow()

    private val _isSyncStatusError = MutableStateFlow(false)
    val isSyncStatusError: StateFlow<Boolean> = _isSyncStatusError.asStateFlow()

    /** 메인 화면 스낵바용 단발성 동기화 알림 메시지 (이용 안내 시트 외부에서 소비) */
    private val _syncNoticeMessage = MutableStateFlow<String?>(null)
    val syncNoticeMessage: StateFlow<String?> = _syncNoticeMessage.asStateFlow()

    private val restoredCameraPosition: CameraPositionState? = run {
        val lat = savedStateHandle.get<Double>(KEY_CAMERA_LAT)
        val lng = savedStateHandle.get<Double>(KEY_CAMERA_LNG)
        val zoom = savedStateHandle.get<Double>(KEY_CAMERA_ZOOM)
        if (lat != null && lng != null && zoom != null) CameraPositionState(lat, lng, zoom) else null
    }

    private val _viewport = MutableStateFlow<CameraViewport?>(null)
    private val _zoom = MutableStateFlow(restoredCameraPosition?.zoom ?: JeonnamSigungu.DEFAULT_ZOOM)
    private val _isListSheetOpen = MutableStateFlow(false)
    private val _lastCameraPosition = MutableStateFlow(restoredCameraPosition)
    val lastCameraPosition: StateFlow<CameraPositionState?> = _lastCameraPosition.asStateFlow()

    private val _searchQuery = MutableStateFlow(savedStateHandle.get<String>(KEY_SEARCH_QUERY).orEmpty())
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategories = MutableStateFlow(
        savedStateHandle.get<ArrayList<String>>(KEY_SELECTED_CATEGORIES)
            ?.map { StoreCategory.fromCode(it) }
            ?.toSet()
            ?: emptySet(),
    )
    val selectedCategories: StateFlow<Set<StoreCategory>> = _selectedCategories.asStateFlow()

    private val _selectedSigungu = MutableStateFlow(savedStateHandle.get<String>(KEY_SELECTED_SIGUNGU))
    val selectedSigungu: StateFlow<String?> = _selectedSigungu.asStateFlow()

    private val _onlyBookmarked = MutableStateFlow(savedStateHandle.get<Boolean>(KEY_ONLY_BOOKMARKED) ?: false)
    val onlyBookmarked: StateFlow<Boolean> = _onlyBookmarked.asStateFlow()

    private val _onlyUngeocoded = MutableStateFlow(savedStateHandle.get<Boolean>(KEY_ONLY_UNGEOCODED) ?: false)
    val onlyUngeocoded: StateFlow<Boolean> = _onlyUngeocoded.asStateFlow()

    private val _sortOption = MutableStateFlow(SortOption.DISTANCE)
    val sortOption: StateFlow<SortOption> = _sortOption.asStateFlow()

    private val _bookmarkSortOption = MutableStateFlow(BookmarkSortOption.RECENT)
    val bookmarkSortOption: StateFlow<BookmarkSortOption> = _bookmarkSortOption.asStateFlow()

    private val _userLocation = MutableStateFlow<LatLngPoint?>(null)
    val userLocation: StateFlow<LatLngPoint?> = _userLocation.asStateFlow()

    private val _previewStore = MutableStateFlow<Store?>(null)
    val previewStore: StateFlow<Store?> = observeLiveStore(_previewStore)

    private val _detailStore = MutableStateFlow<Store?>(null)
    val selectedStore: StateFlow<Store?> = observeLiveStore(_detailStore)

    /** 지도 위 강조 핀으로 표시할 매장(상세 시트 우선, 없으면 하단 프리뷰 카드 매장) */
    val highlightedStore: StateFlow<Store?> = combine(selectedStore, previewStore) { detail, preview ->
        detail ?: preview
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _selectedBuildingGroup = MutableStateFlow<SameLocationGroup?>(null)
    val selectedBuildingGroup: StateFlow<SameLocationGroup?> = _selectedBuildingGroup.flatMapLatest { group ->
        if (group == null) {
            flowOf(null)
        } else {
            val ids = group.stores.map { it.id }
            combine(
                repository.observeStoresByIds(ids),
                repository.observeBookmarkedIds(),
                _userLocation,
            ) { byId, bookmarkedIds, loc ->
                val refreshed = group.stores.map { snapshot ->
                    val latest = byId[snapshot.id] ?: snapshot
                    latest.copy(isBookmarked = snapshot.id in bookmarkedIds).withDistanceFrom(loc)
                }
                group.copy(stores = refreshed)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private fun observeLiveStore(source: StateFlow<Store?>): StateFlow<Store?> =
        source.flatMapLatest { snapshot ->
            if (snapshot == null) {
                flowOf(null)
            } else {
                combine(
                    repository.observeStoresByIds(listOf(snapshot.id)),
                    repository.observeBookmarkedIds(),
                    _userLocation,
                ) { byId, bookmarkedIds, loc ->
                    val latest = byId[snapshot.id] ?: snapshot
                    latest.copy(isBookmarked = snapshot.id in bookmarkedIds).withDistanceFrom(loc)
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _pendingCameraCommand = MutableStateFlow<CameraMoveCommand?>(null)
    val pendingCameraCommand: StateFlow<CameraMoveCommand?> = _pendingCameraCommand.asStateFlow()

    private val _pendingZoomCommand = MutableStateFlow<ZoomStepCommand?>(null)
    val pendingZoomCommand: StateFlow<ZoomStepCommand?> = _pendingZoomCommand.asStateFlow()

    /** 메뉴에서 영구 설정한 '내 발급 카드사 기본 필터' */
    val defaultCardIssuer: StateFlow<CardIssuerFilter> = prefs.cardIssuerFilterFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        CardIssuerFilter.ALL,
    )

    /** 지도·검색에서 일시적으로 변경한 카드사 필터(null이면 defaultCardIssuer 사용) */
    private val _cardIssuerOverride = MutableStateFlow(
        savedStateHandle.get<String>(KEY_CARD_ISSUER_OVERRIDE)?.let { CardIssuerFilter.fromCode(it) },
    )

    val cardIssuer: StateFlow<CardIssuerFilter> = combine(
        defaultCardIssuer,
        _cardIssuerOverride,
    ) { defaultIssuer, overrideIssuer ->
        overrideIssuer ?: defaultIssuer
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        CardIssuerFilter.ALL,
    )

    val themeMode: StateFlow<AppThemeMode> = prefs.themeModeFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        AppThemeMode.SYSTEM,
    )

    val externalMapPreference: StateFlow<ExternalMapPreference> = prefs.externalMapPreferenceFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        ExternalMapPreference.BOTH,
    )

    val mapVisualStyle: StateFlow<MapVisualStyle> = prefs.mapVisualStyleFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        MapVisualStyle.NORMAL,
    )

    val travelMode: StateFlow<TravelMode> = prefs.travelModeFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        TravelMode.CAR,
    )

    val datasetStats: StateFlow<DatasetStats> = repository.observeDatasetStats().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        DatasetStats(),
    )

    val syncMetadata: StateFlow<SyncMetadata> = repository.observeSyncMetadata().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        SyncMetadata(),
    )

    val policyInfo: StateFlow<PolicyInfo> = repository.observePolicyInfo().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        PolicyInfo(),
    )

    val bookmarkedStores: StateFlow<List<Store>> = combine(
        repository.observeBookmarkedStores(),
        _userLocation,
        _bookmarkSortOption,
    ) { stores, loc, sort ->
        val withDist = if (loc != null) stores.map { it.withDistanceFrom(loc) } else stores
        when (sort) {
            BookmarkSortOption.RECENT -> withDist
            BookmarkSortOption.DISTANCE -> withDist.sortedWith(
                compareBy<Store> { it.distanceMeters ?: Double.MAX_VALUE }.thenBy { it.name },
            )
            BookmarkSortOption.NAME -> withDist.sortedBy { it.name }
        }
    }.flowOn(defaultDispatcher).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList(),
    )

    val bookmarkCount: StateFlow<Int> = repository.observeBookmarkCount().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        0,
    )

    val storeNotes: StateFlow<Map<String, String>> = repository.observeStoreNotes().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyMap(),
    )

    val recentSearches: StateFlow<List<String>> = repository.observeRecentSearches().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList(),
    )

    private val debouncedRegionFilter = combine(
        _searchQuery.debounce(150),
        _selectedCategories,
        _selectedSigungu,
        cardIssuer,
        _onlyBookmarked,
    ) { query, categories, sigungu, issuer, onlyBookmarked ->
        RegionFilterState(
            query = query,
            categories = categories,
            sigungu = sigungu,
            cardIssuer = issuer,
            onlyBookmarked = onlyBookmarked,
        )
    }.distinctUntilChanged()

    private val debouncedFilter: StateFlow<MapFilterState?> = combine(
        _viewport.debounce { if (it == null) 0L else 250L },
        debouncedRegionFilter,
    ) { viewport, region ->
        MapFilterState(
            bounds = viewport?.bounds,
            zoom = viewport?.zoom ?: _zoom.value,
            query = region.query,
            categories = region.categories,
            sigungu = region.sigungu,
            cardIssuer = region.cardIssuer,
            onlyBookmarked = region.onlyBookmarked,
        )
    }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * 광역 시·군 배지 줌(`zoom <= SIGUNGU_MAX_ZOOM`)에서는 목록 시트가 열려 있지 않으면
     * 영역 내 전체 매장 행 로드·거리계산·정렬을 생략하고 경량 COUNT 쿼리만 사용한다.
     * `bounds`와 같은 디바운스 시점의 `zoom`을 기준으로 판정해 줌인 직전 구 광역 bounds 쿼리를 방지한다.
     */
    private val shouldLoadBoundsList: Flow<Boolean> = combine(
        debouncedFilter.map { it?.zoom ?: _zoom.value }.distinctUntilChanged(),
        _isListSheetOpen,
    ) { z, isListOpen ->
        isListOpen || !ZoomDisplayPolicy.isSigunguZoom(z)
    }.distinctUntilChanged()

    private val rawBoundsListState: StateFlow<BoundsListState> = combine(
        debouncedFilter,
        _isListSheetOpen,
    ) { filter, isListOpen ->
        if (filter == null) return@combine null
        val shouldLoad = isListOpen || !ZoomDisplayPolicy.isSigunguZoom(filter.zoom)
        if (shouldLoad) filter else null
    }.distinctUntilChanged().flatMapLatest { f ->
        if (f == null) {
            flowOf(BoundsListState.Skipped)
        } else {
            val bounds = f.bounds ?: return@flatMapLatest flowOf(BoundsListState.Loaded(emptyList()))
            repository.observeStoresInBounds(
                bounds = bounds,
                query = f.query,
                categories = f.categories,
                sigungu = f.sigungu,
                cardIssuer = f.cardIssuer,
                onlyBookmarked = f.onlyBookmarked,
            ).map<List<Store>, BoundsListState> { BoundsListState.Loaded(it) }
                .onStart { emit(BoundsListState.Loading) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BoundsListState.Skipped)

    val isStoresInBoundsLoading: StateFlow<Boolean> = rawBoundsListState
        .map { it is BoundsListState.Loading }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val storesInBounds: StateFlow<List<Store>> = combine(
        rawBoundsListState.scan(emptyList<Store>()) { previous, state ->
            when (state) {
                BoundsListState.Skipped -> emptyList()
                BoundsListState.Loading -> previous
                is BoundsListState.Loaded -> state.stores
            }
        }.distinctUntilChanged(),
        _userLocation,
        _sortOption,
    ) { stores, loc, sort ->
        if (stores.isEmpty()) return@combine emptyList()
        val withDist = if (loc != null) {
            stores.map { s ->
                val d = if (s.latitude != null && s.longitude != null) {
                    DistanceCalculator.distanceMeters(loc.latitude, loc.longitude, s.latitude, s.longitude)
                } else {
                    null
                }
                s.copy(distanceMeters = d)
            }
        } else {
            stores
        }
        when (sort) {
            SortOption.DISTANCE -> withDist.sortedWith(
                compareBy<Store> { it.distanceMeters ?: Double.MAX_VALUE }.thenBy { it.name },
            )
            SortOption.NAME -> withDist.sortedBy { it.name }
        }
    }.flowOn(defaultDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val visibleStoreCount: StateFlow<Int> = shouldLoadBoundsList.flatMapLatest { shouldLoad ->
        if (shouldLoad) {
            rawBoundsListState
                .filterIsInstance<BoundsListState.Loaded>()
                .map { it.stores.size }
        } else {
            debouncedFilter.flatMapLatest { f ->
                val bounds = f?.bounds ?: return@flatMapLatest flowOf(0)
                repository.observeStoreCountInBounds(
                    bounds = bounds,
                    query = f.query,
                    categories = f.categories,
                    sigungu = f.sigungu,
                    cardIssuer = f.cardIssuer,
                    onlyBookmarked = f.onlyBookmarked,
                )
            }
        }
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val sigunguCounts: StateFlow<List<SigunguAggregate>> = debouncedRegionFilter.flatMapLatest { f ->
        repository.observeSigunguCounts(
            bounds = GeoBounds.JEONNAM_DEFAULT,
            query = f.query,
            categories = f.categories,
            sigungu = f.sigungu,
            cardIssuer = f.cardIssuer,
            onlyBookmarked = f.onlyBookmarked,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 시·군 선택 시트에서 현재 필터(특정 시·군 제외) 기준 전남 22개 시·군별 건수를 표시하기 위한 집계 */
    val allSigunguCounts: StateFlow<List<SigunguAggregate>> = debouncedRegionFilter
        .map { it.copy(sigungu = null) }
        .distinctUntilChanged()
        .flatMapLatest { f ->
            repository.observeSigunguCounts(
                bounds = GeoBounds.JEONNAM_DEFAULT,
                query = f.query,
                categories = f.categories,
                sigungu = null,
                cardIssuer = f.cardIssuer,
                onlyBookmarked = f.onlyBookmarked,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 검색 오버레이(전체 사용처 대상)에서 시·군 선택 시트 건수를 표시하기 위한 집계 */
    val searchSigunguCounts: StateFlow<List<SigunguAggregate>> = debouncedRegionFilter
        .map { it.copy(sigungu = null, onlyBookmarked = false) }
        .distinctUntilChanged()
        .flatMapLatest { f ->
            repository.observeSigunguCounts(
                bounds = GeoBounds.JEONNAM_DEFAULT,
                query = f.query,
                categories = f.categories,
                sigungu = null,
                cardIssuer = f.cardIssuer,
                onlyBookmarked = false,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val ungeocodedCount: StateFlow<Int> = combine(
        _searchQuery.debounce(150),
        _selectedCategories,
        _selectedSigungu,
        cardIssuer,
    ) { q, cats, sg, issuer ->
        UngeocodedParams(q, cats, sg, issuer)
    }.distinctUntilChanged().flatMapLatest { p ->
        repository.observeUngeocodedCount(
            query = p.query,
            categories = p.categories,
            sigungu = p.sigungu,
            cardIssuer = p.issuer,
            onlyBookmarked = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val displayMode: StateFlow<MapDisplayMode> = combine(_zoom, visibleStoreCount) { z, count ->
        ZoomDisplayPolicy.resolve(z, count)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MapDisplayMode.INDIVIDUAL_PIN)

    val coordinateGroups: StateFlow<List<SameLocationGroup>> = combine(storesInBounds, displayMode) { list, mode ->
        if (mode == MapDisplayMode.INDIVIDUAL_PIN) StoreClusterer.groupSameLocations(list) else emptyList()
    }.flowOn(defaultDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val clusterItems: StateFlow<List<ClusterItem>> = combine(storesInBounds, _zoom, displayMode) { list, z, mode ->
        if (mode == MapDisplayMode.CLUSTER) StoreClusterer.cluster(list, z) else emptyList()
    }.flowOn(defaultDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val searchResults: StateFlow<List<Store>> = combine(
        _searchQuery.debounce(150),
        _selectedCategories,
        _selectedSigungu,
        cardIssuer,
        _userLocation,
        _onlyUngeocoded,
        _sortOption,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        SearchParams(
            query = arr[0] as String,
            categories = arr[1] as Set<StoreCategory>,
            sigungu = arr[2] as String?,
            issuer = arr[3] as CardIssuerFilter,
            loc = arr[4] as LatLngPoint?,
            onlyUngeocoded = arr[5] as Boolean,
            sortOption = arr[6] as SortOption,
        )
    }.distinctUntilChanged().flatMapLatest { p ->
        repository.searchAllStores(
            query = p.query,
            categories = p.categories,
            sigungu = p.sigungu,
            cardIssuer = p.issuer,
            onlyBookmarked = false,
            limit = 200,
            sortByDistance = p.sortOption == SortOption.DISTANCE && p.loc != null,
            userLat = p.loc?.latitude,
            userLng = p.loc?.longitude,
            onlyUngeocoded = p.onlyUngeocoded,
        ).map { list ->
            if (p.loc == null) list
            else list.map { s ->
                val d = if (s.latitude != null && s.longitude != null) {
                    DistanceCalculator.distanceMeters(p.loc.latitude, p.loc.longitude, s.latitude, s.longitude)
                } else null
                s.copy(distanceMeters = d)
            }
        }
    }.flowOn(defaultDispatcher).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private data class SearchParams(
        val query: String,
        val categories: Set<StoreCategory>,
        val sigungu: String?,
        val issuer: CardIssuerFilter,
        val loc: LatLngPoint?,
        val onlyUngeocoded: Boolean,
        val sortOption: SortOption,
    )

    private data class UngeocodedParams(
        val query: String,
        val categories: Set<StoreCategory>,
        val sigungu: String?,
        val issuer: CardIssuerFilter,
    )

    init {
        viewModelScope.launch {
            repository.ensureSeedLoaded { _syncProgress.value = it }
            _isInitialReady.value = true
            requestRemoteSync(force = false)
        }
    }

    fun requestRemoteSync(force: Boolean = true) {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            _isManualSyncing.value = force
            try {
                _syncProgress.value = SyncProgress(
                    stage = SyncStage.CHECKING_MANIFEST,
                    progress = 0f,
                    message = "최신 사용처 데이터 확인 중...",
                    isIndeterminate = true,
                )
                _syncStatusMessage.value = null
                _isSyncStatusError.value = false
                val res = repository.syncFromRemote(force = force) { _syncProgress.value = it }
                when (res) {
                    is SyncResult.Updated -> {
                        val msg = "최신 사용처 ${res.totalCount}곳 동기화 완료 (${res.version})"
                        _syncStatusMessage.value = msg
                        _syncNoticeMessage.value = msg
                        _isSyncStatusError.value = false
                    }
                    is SyncResult.UpToDate -> {
                        if (force) {
                            val msg = "이미 최신 사용처 데이터입니다."
                            _syncStatusMessage.value = msg
                            _syncNoticeMessage.value = msg
                        }
                        _isSyncStatusError.value = false
                    }
                    is SyncResult.SkippedNotConfigured -> {
                        if (force) {
                            val msg = "동기화 서버 URL이 설정되지 않아 내장 데이터를 사용 중입니다."
                            _syncStatusMessage.value = msg
                            _syncNoticeMessage.value = msg
                        }
                        _isSyncStatusError.value = false
                    }
                    is SyncResult.Failed -> {
                        _syncStatusMessage.value = res.message
                        if (force) {
                            _syncNoticeMessage.value = res.message
                        }
                        _isSyncStatusError.value = true
                    }
                    is SyncResult.SeedLoaded -> Unit
                }
            } finally {
                _isSyncing.value = false
                _isManualSyncing.value = false
            }
        }
    }

    fun consumeSyncNoticeMessage() {
        _syncNoticeMessage.value = null
    }

    fun setListSheetOpen(open: Boolean) {
        _isListSheetOpen.value = open
    }

    fun onCameraIdle(bounds: GeoBounds, zoom: Double, center: LatLngPoint? = null) {
        _viewport.value = CameraViewport(bounds, zoom)
        _zoom.value = zoom
        if (center != null) {
            _lastCameraPosition.value = CameraPositionState(center.latitude, center.longitude, zoom)
            savedStateHandle[KEY_CAMERA_LAT] = center.latitude
            savedStateHandle[KEY_CAMERA_LNG] = center.longitude
            savedStateHandle[KEY_CAMERA_ZOOM] = zoom
        }
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
        savedStateHandle[KEY_SEARCH_QUERY] = query
    }

    fun commitSearchQuery(query: String) {
        _searchQuery.value = query
        savedStateHandle[KEY_SEARCH_QUERY] = query
        viewModelScope.launch { repository.recordRecentSearch(query) }
    }

    fun deleteRecentSearch(query: String) {
        viewModelScope.launch { repository.deleteRecentSearch(query) }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { repository.clearRecentSearches() }
    }

    private fun updateSelectedCategories(next: Set<StoreCategory>) {
        _selectedCategories.value = next
        savedStateHandle[KEY_SELECTED_CATEGORIES] = ArrayList(next.map { it.code })
    }

    fun toggleCategory(category: StoreCategory) {
        val next = _selectedCategories.value.toMutableSet()
        if (!next.add(category)) next.remove(category)
        updateSelectedCategories(next)
    }

    fun selectSingleCategory(category: StoreCategory) {
        updateSelectedCategories(setOf(category))
    }

    fun clearCategories() {
        updateSelectedCategories(emptySet())
    }

    fun toggleOnlyBookmarked() {
        setOnlyBookmarked(!_onlyBookmarked.value)
    }

    fun setOnlyBookmarked(enabled: Boolean) {
        _onlyBookmarked.value = enabled
        savedStateHandle[KEY_ONLY_BOOKMARKED] = enabled
    }

    fun toggleOnlyUngeocoded() {
        setOnlyUngeocoded(!_onlyUngeocoded.value)
    }

    fun setOnlyUngeocoded(enabled: Boolean) {
        _onlyUngeocoded.value = enabled
        savedStateHandle[KEY_ONLY_UNGEOCODED] = enabled
    }

    /** 검색어는 유지하고 업종·시군·즐겨찾기·위치 미확인·일시적 카드사 필터만 초기화 */
    fun resetExtraFilters() {
        updateSelectedCategories(emptySet())
        _selectedSigungu.value = null
        savedStateHandle[KEY_SELECTED_SIGUNGU] = null
        setOnlyBookmarked(false)
        setOnlyUngeocoded(false)
        _cardIssuerOverride.value = null
        savedStateHandle[KEY_CARD_ISSUER_OVERRIDE] = null
    }

    fun resetAllFilters() {
        onSearchQueryChange("")
        resetExtraFilters()
    }

    fun moveToJeonnamOverview() {
        moveCameraTo(JeonnamSigungu.DEFAULT_LAT, JeonnamSigungu.DEFAULT_LNG, 10.0)
    }

    fun selectSigungu(sigungu: String?) {
        _selectedSigungu.value = sigungu
        savedStateHandle[KEY_SELECTED_SIGUNGU] = sigungu
        if (sigungu != null) {
            JeonnamSigungu.findByName(sigungu)?.let { reg ->
                if (reg.centerLat != null && reg.centerLng != null) {
                    moveCameraTo(reg.centerLat, reg.centerLng, reg.defaultZoom)
                }
            }
        }
    }

    /** 지도/검색 상단 칩에서 일시적으로 카드사 필터 전환(영구 기본 설정은 보존) */
    fun selectCardIssuer(filter: CardIssuerFilter) {
        val next = if (filter == defaultCardIssuer.value) null else filter
        _cardIssuerOverride.value = next
        savedStateHandle[KEY_CARD_ISSUER_OVERRIDE] = next?.code
    }

    /** 메뉴에서 '내 발급 카드사 기본 필터'를 영구 저장 */
    fun setDefaultCardIssuer(filter: CardIssuerFilter) {
        _cardIssuerOverride.value = null
        savedStateHandle[KEY_CARD_ISSUER_OVERRIDE] = null
        viewModelScope.launch { prefs.setCardIssuerFilter(filter) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    fun setExternalMapPreference(pref: ExternalMapPreference) {
        viewModelScope.launch { prefs.setExternalMapPreference(pref) }
    }

    fun setTravelMode(mode: TravelMode) {
        viewModelScope.launch { prefs.setTravelMode(mode) }
    }

    fun toggleMapVisualStyle() {
        val next = if (mapVisualStyle.value == MapVisualStyle.NORMAL) {
            MapVisualStyle.SKYVIEW
        } else {
            MapVisualStyle.NORMAL
        }
        viewModelScope.launch { prefs.setMapVisualStyle(next) }
    }

    fun setSortOption(option: SortOption) {
        _sortOption.value = option
    }

    fun setBookmarkSortOption(option: BookmarkSortOption) {
        _bookmarkSortOption.value = option
    }

    fun updateUserLocation(lat: Double, lng: Double, moveCamera: Boolean = false) {
        _userLocation.value = LatLngPoint(lat, lng)
        if (moveCamera) moveCameraTo(lat, lng, 15.0)
    }

    /** 지도 핀 탭 시 하단 컴팩트 프리뷰 카드로 선택 */
    fun selectPreviewStore(store: Store?, moveCamera: Boolean = false) {
        _previewStore.value = store
        if (store != null && moveCamera && store.latitude != null && store.longitude != null) {
            moveCameraTo(store.latitude, store.longitude, 16.0)
        }
    }

    /** 상세 바텀시트 열기(null 전달 시 닫기) */
    fun selectStore(store: Store?, moveCamera: Boolean = false) {
        _detailStore.value = store
        if (store != null) {
            if (store.hasLocation) {
                _previewStore.value = store
            }
            if (moveCamera && store.latitude != null && store.longitude != null) {
                moveCameraTo(store.latitude, store.longitude, 16.0)
            }
        }
    }

    fun clearMapSelection() {
        _previewStore.value = null
        _detailStore.value = null
    }

    fun selectBuildingGroup(group: SameLocationGroup?) {
        _selectedBuildingGroup.value = group
    }

    fun toggleBookmark(storeId: String, onResult: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            val nowBookmarked = repository.toggleBookmark(storeId)
            onResult?.invoke(nowBookmarked)
        }
    }

    private fun Store.withDistanceFrom(loc: LatLngPoint?): Store {
        if (loc == null || latitude == null || longitude == null) return this
        val d = DistanceCalculator.distanceMeters(loc.latitude, loc.longitude, latitude, longitude)
        return copy(distanceMeters = d)
    }

    fun saveStoreNote(storeId: String, note: String) {
        viewModelScope.launch { repository.saveStoreNote(storeId, note) }
    }

    fun moveCameraTo(lat: Double, lng: Double, zoom: Double = 14.0) {
        _pendingCameraCommand.value = CameraMoveCommand(
            id = commandIdGen.getAndIncrement(),
            latitude = lat,
            longitude = lng,
            zoom = zoom,
        )
    }

    fun consumeCameraCommand(id: Long) {
        if (_pendingCameraCommand.value?.id == id) _pendingCameraCommand.value = null
    }

    fun stepZoom(delta: Int) {
        _pendingZoomCommand.value = ZoomStepCommand(commandIdGen.getAndIncrement(), delta)
    }

    fun consumeZoomCommand(id: Long) {
        if (_pendingZoomCommand.value?.id == id) _pendingZoomCommand.value = null
    }

    companion object {
        private const val KEY_SEARCH_QUERY = "search_query"
        private const val KEY_SELECTED_CATEGORIES = "selected_categories"
        private const val KEY_SELECTED_SIGUNGU = "selected_sigungu"
        private const val KEY_ONLY_BOOKMARKED = "only_bookmarked"
        private const val KEY_ONLY_UNGEOCODED = "only_ungeocoded"
        private const val KEY_CARD_ISSUER_OVERRIDE = "card_issuer_override"
        private const val KEY_CAMERA_LAT = "camera_lat"
        private const val KEY_CAMERA_LNG = "camera_lng"
        private const val KEY_CAMERA_ZOOM = "camera_zoom"
    }
}
