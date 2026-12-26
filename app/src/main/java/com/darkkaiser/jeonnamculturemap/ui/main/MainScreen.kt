package com.darkkaiser.jeonnamculturemap.ui.main

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.JeonnamSigungu
import com.darkkaiser.jeonnamculturemap.domain.model.SortOption
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.ui.common.StoreRowItem
import com.darkkaiser.jeonnamculturemap.ui.detail.StoreDetailSheet
import com.darkkaiser.jeonnamculturemap.ui.detail.icon
import com.darkkaiser.jeonnamculturemap.ui.guide.CultureCardGuideSheet
import com.darkkaiser.jeonnamculturemap.ui.map.KakaoMapContainer
import com.darkkaiser.jeonnamculturemap.ui.menu.AppMenuDrawer
import com.darkkaiser.jeonnamculturemap.ui.menu.BookmarksSheet
import com.darkkaiser.jeonnamculturemap.ui.search.SearchOverlayScreen
import com.darkkaiser.jeonnamculturemap.ui.splash.SplashScreen
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainMapViewModel) {
    val isInitialReady by viewModel.isInitialReady.collectAsStateWithLifecycle()
    val syncProgress by viewModel.syncProgress.collectAsStateWithLifecycle()

    if (!isInitialReady) {
        SplashScreen(progress = syncProgress)
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val storesInBounds by viewModel.storesInBounds.collectAsStateWithLifecycle()
    val sigunguCounts by viewModel.sigunguCounts.collectAsStateWithLifecycle()
    val displayMode by viewModel.displayMode.collectAsStateWithLifecycle()
    val coordinateGroups by viewModel.coordinateGroups.collectAsStateWithLifecycle()
    val clusterItems by viewModel.clusterItems.collectAsStateWithLifecycle()
    val selectedStore by viewModel.selectedStore.collectAsStateWithLifecycle()
    val selectedBuildingGroup by viewModel.selectedBuildingGroup.collectAsStateWithLifecycle()
    val userLocation by viewModel.userLocation.collectAsStateWithLifecycle()
    val pendingCamera by viewModel.pendingCameraCommand.collectAsStateWithLifecycle()
    val pendingZoom by viewModel.pendingZoomCommand.collectAsStateWithLifecycle()

    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedCategories by viewModel.selectedCategories.collectAsStateWithLifecycle()
    val selectedSigungu by viewModel.selectedSigungu.collectAsStateWithLifecycle()
    val cardIssuer by viewModel.cardIssuer.collectAsStateWithLifecycle()
    val sortOption by viewModel.sortOption.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val externalMapPref by viewModel.externalMapPreference.collectAsStateWithLifecycle()
    val mapVisualStyle by viewModel.mapVisualStyle.collectAsStateWithLifecycle()
    val datasetStats by viewModel.datasetStats.collectAsStateWithLifecycle()
    val syncMetadata by viewModel.syncMetadata.collectAsStateWithLifecycle()
    val policyInfo by viewModel.policyInfo.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val syncStatusMessage by viewModel.syncStatusMessage.collectAsStateWithLifecycle()
    val isSyncStatusError by viewModel.isSyncStatusError.collectAsStateWithLifecycle()
    val bookmarkedStores by viewModel.bookmarkedStores.collectAsStateWithLifecycle()
    val bookmarkCount by viewModel.bookmarkCount.collectAsStateWithLifecycle()
    val storeNotes by viewModel.storeNotes.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()

    var showSearchOverlay by remember { mutableStateOf(false) }
    var showGuideSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showListSheet by remember { mutableStateOf(false) }
    var showSigunguMenu by remember { mutableStateOf(false) }
    var bannerDismissed by remember { mutableStateOf(false) }

    @SuppressLint("MissingPermission")
    fun fetchCurrentLocation() {
        val fused = LocationServices.getFusedLocationProviderClient(context)
        fused.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) {
                viewModel.updateUserLocation(loc.latitude, loc.longitude, moveCamera = true)
            }
        }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) fetchCurrentLocation()
    }

    fun requestMyLocation() {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED) {
            fetchCurrentLocation()
        } else {
            locationLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            AppMenuDrawer(
                bookmarkCount = bookmarkCount,
                cardIssuer = cardIssuer,
                themeMode = themeMode,
                externalMapPref = externalMapPref,
                onSelectCardIssuer = { viewModel.selectCardIssuer(it) },
                onSelectTheme = { viewModel.setThemeMode(it) },
                onSelectExternalMap = { viewModel.setExternalMapPreference(it) },
                onOpenGuide = {
                    scope.launch { drawerState.close() }
                    showGuideSheet = true
                },
                onOpenBookmarks = {
                    scope.launch { drawerState.close() }
                    showBookmarksSheet = true
                },
            )
        },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            KakaoMapContainer(
                displayMode = displayMode,
                mapVisualStyle = mapVisualStyle,
                sigunguCounts = sigunguCounts,
                storesInBounds = storesInBounds,
                coordinateGroups = coordinateGroups,
                clusterItems = clusterItems,
                selectedStore = selectedStore,
                userLocation = userLocation,
                pendingCameraCommand = pendingCamera,
                onCameraCommandConsumed = { viewModel.consumeCameraCommand(it) },
                pendingZoomCommand = pendingZoom,
                onZoomCommandConsumed = { viewModel.consumeZoomCommand(it) },
                onCameraIdle = { b, z -> viewModel.onCameraIdle(b, z) },
                onSigunguBadgeClick = { agg -> viewModel.moveCameraTo(agg.centerLat, agg.centerLng, 13.5) },
                onStorePinClick = { store -> viewModel.selectStore(store) },
                onBuildingGroupClick = { group -> viewModel.selectBuildingGroup(group) },
                onMapClick = { viewModel.selectStore(null) },
                onOpenSearch = { showSearchOverlay = true },
                modifier = Modifier.fillMaxSize(),
            )

            // 상단 검색바 + 공지 배너 + 카드사/시군/업종 필터
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 4.dp,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Outlined.Menu, contentDescription = "메뉴")
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showSearchOverlay = true }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = searchQuery.ifBlank { "전남청년 문화복지카드 사용처 검색" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (searchQuery.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (searchQuery.isNotBlank()) {
                            IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = "검색어 지우기")
                            }
                        }
                        IconButton(onClick = { showGuideSheet = true }) {
                            Icon(
                                Icons.Outlined.Info,
                                contentDescription = "이용 안내",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                // 원격 공지 배너 (관리자 웹에서 설정 시 표시)
                if (policyInfo.noticeBanner.isNotBlank() && !bannerDismissed) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showGuideSheet = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Campaign,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = policyInfo.noticeBanner,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { bannerDismissed = true },
                                modifier = Modifier.size(24.dp),
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = "닫기", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 1줄: 카드사 필터 (광주은행/농협카드) + 시·군 선택
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CardIssuerFilter.entries.forEach { issuer ->
                        FilterChip(
                            selected = cardIssuer == issuer,
                            onClick = { viewModel.selectCardIssuer(issuer) },
                            leadingIcon = if (issuer != CardIssuerFilter.ALL) {
                                { Icon(Icons.Outlined.CreditCard, contentDescription = null, modifier = Modifier.size(15.dp)) }
                            } else null,
                            label = { Text(issuer.shortLabel) },
                        )
                    }

                    Box {
                        FilterChip(
                            selected = selectedSigungu != null,
                            onClick = { showSigunguMenu = true },
                            label = { Text(selectedSigungu ?: "전남 22개 시·군") },
                        )
                        DropdownMenu(
                            expanded = showSigunguMenu,
                            onDismissRequest = { showSigunguMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("전체 시·군") },
                                onClick = {
                                    viewModel.selectSigungu(null)
                                    showSigunguMenu = false
                                },
                            )
                            JeonnamSigungu.regions.forEach { region ->
                                DropdownMenuItem(
                                    text = { Text("${region.name} (${region.defaultIssuer.shortLabel})") },
                                    onClick = {
                                        viewModel.selectSigungu(region.name)
                                        showSigunguMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                // 2줄: 8개 업종 필터 칩
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedCategories.isEmpty(),
                        onClick = { viewModel.clearCategories() },
                        label = { Text("전체 업종") },
                    )
                    StoreCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = cat in selectedCategories,
                            onClick = { viewModel.toggleCategory(cat) },
                            leadingIcon = {
                                Icon(cat.icon, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = { Text(cat.shortLabel) },
                        )
                    }
                }
            }

            // 우측 지도 컨트롤 버튼
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallFloatingActionButton(onClick = { viewModel.toggleMapVisualStyle() }) {
                    Icon(Icons.Outlined.Layers, contentDescription = "지도 스타일 전환")
                }
                SmallFloatingActionButton(onClick = { viewModel.stepZoom(+1) }) {
                    Icon(Icons.Outlined.Add, contentDescription = "확대")
                }
                SmallFloatingActionButton(onClick = { viewModel.stepZoom(-1) }) {
                    Icon(Icons.Outlined.Remove, contentDescription = "축소")
                }
                SmallFloatingActionButton(onClick = { requestMyLocation() }) {
                    Icon(Icons.Outlined.MyLocation, contentDescription = "내 위치")
                }
            }

            // 하단 사용처 목록 열기 바
            FloatingActionButton(
                onClick = { showListSheet = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.List, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "이 지역 사용처 ${storesInBounds.size}곳 보기 (${displayMode.badgeLabel})",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    // 검색 오버레이
    if (showSearchOverlay) {
        SearchOverlayScreen(
            query = searchQuery,
            cardIssuer = cardIssuer,
            recentSearches = recentSearches,
            results = searchResults,
            storeNotes = storeNotes,
            onQueryChange = { viewModel.onSearchQueryChange(it) },
            onCardIssuerChange = { viewModel.selectCardIssuer(it) },
            onSelectRecent = { viewModel.onSearchQueryChange(it) },
            onDeleteRecent = { viewModel.deleteRecentSearch(it) },
            onClearRecent = { viewModel.clearRecentSearches() },
            onSelectStore = { store ->
                viewModel.commitSearchQuery(searchQuery)
                showSearchOverlay = false
                viewModel.selectStore(store, moveCamera = true)
            },
            onToggleBookmark = { viewModel.toggleBookmark(it) },
            onClose = { showSearchOverlay = false },
        )
    }

    // 이 지역 사용처 목록 바텀시트
    if (showListSheet) {
        ModalBottomSheet(onDismissRequest = { showListSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "현재 지도 영역 사용처 (${storesInBounds.size}곳)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(
                        onClick = {
                            viewModel.setSortOption(
                                if (sortOption == SortOption.DISTANCE) SortOption.NAME else SortOption.DISTANCE,
                            )
                        },
                    ) {
                        Text(sortOption.label)
                    }
                }
                HorizontalDivider()
                if (storesInBounds.isEmpty()) {
                    Text(
                        text = "현재 지도 영역에 조건에 맞는 사용처가 없습니다.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 460.dp)) {
                        items(storesInBounds, key = { it.id }) { store ->
                            StoreRowItem(
                                store = store,
                                note = storeNotes[store.id],
                                onClick = {
                                    showListSheet = false
                                    viewModel.selectStore(store, moveCamera = true)
                                },
                                onToggleBookmark = { viewModel.toggleBookmark(store.id) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    // 동일 건물 묶음 핀 선택 시트
    selectedBuildingGroup?.let { group ->
        ModalBottomSheet(onDismissRequest = { viewModel.selectBuildingGroup(null) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            ) {
                Text(
                    text = "같은 위치 사용처 ${group.stores.size}곳",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
                HorizontalDivider()
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    items(group.stores, key = { it.id }) { store ->
                        StoreRowItem(
                            store = store,
                            note = storeNotes[store.id],
                            onClick = {
                                viewModel.selectBuildingGroup(null)
                                viewModel.selectStore(store)
                            },
                            onToggleBookmark = { viewModel.toggleBookmark(store.id) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    // 매장 상세 시트
    selectedStore?.let { store ->
        StoreDetailSheet(
            store = store,
            note = storeNotes[store.id].orEmpty(),
            externalMapPreference = externalMapPref,
            onToggleBookmark = { viewModel.toggleBookmark(store.id) },
            onSaveNote = { viewModel.saveStoreNote(store.id, it) },
            onDismiss = { viewModel.selectStore(null) },
        )
    }

    // 이용·신청 안내 시트 (정부24 / 광주은행 / 농협카드 / 원격 정책)
    if (showGuideSheet) {
        CultureCardGuideSheet(
            policyInfo = policyInfo,
            datasetStats = datasetStats,
            syncMetadata = syncMetadata,
            isSyncing = isSyncing,
            syncProgressFlow = viewModel.syncProgress,
            syncStatusMessage = syncStatusMessage,
            isSyncStatusError = isSyncStatusError,
            onRequestSync = { viewModel.requestRemoteSync(force = true) },
            onSelectCategory = { cat ->
                showGuideSheet = false
                viewModel.selectSingleCategory(cat)
            },
            onDismiss = { showGuideSheet = false },
        )
    }

    // 즐겨찾기 시트
    if (showBookmarksSheet) {
        BookmarksSheet(
            stores = bookmarkedStores,
            storeNotes = storeNotes,
            onSelectStore = { store ->
                showBookmarksSheet = false
                viewModel.selectStore(store, moveCamera = true)
            },
            onToggleBookmark = { viewModel.toggleBookmark(it) },
            onDismiss = { showBookmarksSheet = false },
        )
    }
}
