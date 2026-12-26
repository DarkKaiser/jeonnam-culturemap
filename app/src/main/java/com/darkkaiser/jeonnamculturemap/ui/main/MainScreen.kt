package com.darkkaiser.jeonnamculturemap.ui.main

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.LocationSearching
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.JeonnamSigungu
import com.darkkaiser.jeonnamculturemap.domain.model.MapVisualStyle
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.SortOption
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode
import com.darkkaiser.jeonnamculturemap.domain.util.CultureCardDeadlineCalculator
import com.darkkaiser.jeonnamculturemap.domain.util.DistanceCalculator
import com.darkkaiser.jeonnamculturemap.ui.common.CardIssuerFilterChip
import com.darkkaiser.jeonnamculturemap.ui.common.StoreRowItem
import com.darkkaiser.jeonnamculturemap.ui.detail.CardSupportBadge
import com.darkkaiser.jeonnamculturemap.ui.detail.CategoryBadge
import com.darkkaiser.jeonnamculturemap.ui.detail.ExternalMapIntents
import com.darkkaiser.jeonnamculturemap.ui.detail.StoreDetailSheet
import com.darkkaiser.jeonnamculturemap.ui.detail.icon
import com.darkkaiser.jeonnamculturemap.ui.guide.CultureCardGuideSheet
import com.darkkaiser.jeonnamculturemap.ui.map.KakaoMapContainer
import com.darkkaiser.jeonnamculturemap.ui.menu.AppMenuDrawer
import com.darkkaiser.jeonnamculturemap.ui.menu.BookmarksSheet
import com.darkkaiser.jeonnamculturemap.ui.search.SearchOverlayScreen
import com.darkkaiser.jeonnamculturemap.ui.splash.SplashScreen
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.launch
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    val snackbarHostState = remember { SnackbarHostState() }
    val searchSnackbarHostState = remember { SnackbarHostState() }
    val listSnackbarHostState = remember { SnackbarHostState() }
    val bookmarksSnackbarHostState = remember { SnackbarHostState() }

    val storesInBounds by viewModel.storesInBounds.collectAsStateWithLifecycle()
    val sigunguCounts by viewModel.sigunguCounts.collectAsStateWithLifecycle()
    val allSigunguCounts by viewModel.allSigunguCounts.collectAsStateWithLifecycle()
    val searchSigunguCounts by viewModel.searchSigunguCounts.collectAsStateWithLifecycle()
    val ungeocodedCount by viewModel.ungeocodedCount.collectAsStateWithLifecycle()
    val displayMode by viewModel.displayMode.collectAsStateWithLifecycle()
    val coordinateGroups by viewModel.coordinateGroups.collectAsStateWithLifecycle()
    val clusterItems by viewModel.clusterItems.collectAsStateWithLifecycle()
    val previewStore by viewModel.previewStore.collectAsStateWithLifecycle()
    val selectedStore by viewModel.selectedStore.collectAsStateWithLifecycle()
    val highlightedStore by viewModel.highlightedStore.collectAsStateWithLifecycle()
    val selectedBuildingGroup by viewModel.selectedBuildingGroup.collectAsStateWithLifecycle()
    val userLocation by viewModel.userLocation.collectAsStateWithLifecycle()
    val lastCameraPosition by viewModel.lastCameraPosition.collectAsStateWithLifecycle()
    val pendingCamera by viewModel.pendingCameraCommand.collectAsStateWithLifecycle()
    val pendingZoom by viewModel.pendingZoomCommand.collectAsStateWithLifecycle()

    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedCategories by viewModel.selectedCategories.collectAsStateWithLifecycle()
    val selectedSigungu by viewModel.selectedSigungu.collectAsStateWithLifecycle()
    val onlyBookmarked by viewModel.onlyBookmarked.collectAsStateWithLifecycle()
    val onlyUngeocoded by viewModel.onlyUngeocoded.collectAsStateWithLifecycle()
    val defaultCardIssuer by viewModel.defaultCardIssuer.collectAsStateWithLifecycle()
    val cardIssuer by viewModel.cardIssuer.collectAsStateWithLifecycle()
    val sortOption by viewModel.sortOption.collectAsStateWithLifecycle()
    val bookmarkSortOption by viewModel.bookmarkSortOption.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val externalMapPref by viewModel.externalMapPreference.collectAsStateWithLifecycle()
    val mapVisualStyle by viewModel.mapVisualStyle.collectAsStateWithLifecycle()
    val travelMode by viewModel.travelMode.collectAsStateWithLifecycle()
    val datasetStats by viewModel.datasetStats.collectAsStateWithLifecycle()
    val syncMetadata by viewModel.syncMetadata.collectAsStateWithLifecycle()
    val policyInfo by viewModel.policyInfo.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val isManualSyncing by viewModel.isManualSyncing.collectAsStateWithLifecycle()
    val syncStatusMessage by viewModel.syncStatusMessage.collectAsStateWithLifecycle()
    val isSyncStatusError by viewModel.isSyncStatusError.collectAsStateWithLifecycle()
    val syncNoticeMessage by viewModel.syncNoticeMessage.collectAsStateWithLifecycle()
    val bookmarkedStores by viewModel.bookmarkedStores.collectAsStateWithLifecycle()
    val bookmarkCount by viewModel.bookmarkCount.collectAsStateWithLifecycle()
    val storeNotes by viewModel.storeNotes.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val searchResults by viewModel.searchResults.collectAsStateWithLifecycle()

    var showSearchOverlay by rememberSaveable { mutableStateOf(false) }
    var searchQueryBeforeOverlay by rememberSaveable { mutableStateOf("") }
    var searchCommittedInOverlay by rememberSaveable { mutableStateOf(false) }
    var showGuideSheet by rememberSaveable { mutableStateOf(false) }
    var showBookmarksSheet by rememberSaveable { mutableStateOf(false) }
    var showListSheet by rememberSaveable { mutableStateOf(false) }
    var showSigunguSheet by rememberSaveable { mutableStateOf(false) }
    var bannerDismissed by rememberSaveable { mutableStateOf(false) }
    var isLocating by remember { mutableStateOf(false) }
    var pendingMoveCameraAfterPermission by remember { mutableStateOf(true) }
    var locationTokenSource by remember { mutableStateOf<CancellationTokenSource?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            locationTokenSource?.cancel()
            locationTokenSource = null
        }
    }

    val listSheetLazyState = rememberLazyListState()
    val bookmarksLazyState = rememberLazyListState()
    val buildingGroupLazyState = rememberLazyListState()

    LaunchedEffect(selectedBuildingGroup?.key) {
        buildingGroupLazyState.scrollToItem(0)
    }

    LaunchedEffect(showSearchOverlay) {
        if (!showSearchOverlay) searchSnackbarHostState.currentSnackbarData?.dismiss()
    }
    LaunchedEffect(showListSheet) {
        if (!showListSheet) listSnackbarHostState.currentSnackbarData?.dismiss()
    }
    LaunchedEffect(showBookmarksSheet) {
        if (!showBookmarksSheet) bookmarksSnackbarHostState.currentSnackbarData?.dismiss()
    }

    val deadlineInfo = remember(policyInfo.deadlineDate) {
        CultureCardDeadlineCalculator.calculate(policyInfo.deadlineDate)
    }

    val hasActiveFilters = searchQuery.isNotBlank() ||
        selectedCategories.isNotEmpty() ||
        selectedSigungu != null ||
        cardIssuer != defaultCardIssuer ||
        onlyBookmarked ||
        onlyUngeocoded

    fun openSearchOverlay(onlyUngeocodedFilter: Boolean = false) {
        searchQueryBeforeOverlay = searchQuery
        searchCommittedInOverlay = false
        if (onlyUngeocodedFilter) {
            viewModel.setOnlyUngeocoded(true)
        }
        showSearchOverlay = true
    }

    fun focusCameraOnStores(stores: List<Store>) {
        val mapped = stores.filter { it.hasLocation }
        when {
            mapped.size == 1 -> {
                viewModel.selectPreviewStore(mapped.first(), moveCamera = true)
            }
            mapped.size > 1 -> {
                val minLat = mapped.minOf { it.latitude!! }
                val maxLat = mapped.maxOf { it.latitude!! }
                val minLng = mapped.minOf { it.longitude!! }
                val maxLng = mapped.maxOf { it.longitude!! }
                val span = max(maxLat - minLat, maxLng - minLng)
                val targetZoom = when {
                    span <= 0.015 -> 14.5
                    span <= 0.05 -> 13.2
                    span <= 0.15 -> 12.0
                    span <= 0.45 -> 10.8
                    else -> 9.8
                }
                viewModel.moveCameraTo((minLat + maxLat) / 2.0, (minLng + maxLng) / 2.0, targetZoom)
            }
        }
    }

    fun viewSearchResultsOnMap() {
        searchCommittedInOverlay = true
        viewModel.commitSearchQuery(searchQuery)
        viewModel.setOnlyBookmarked(false)
        viewModel.setOnlyUngeocoded(false)
        showSearchOverlay = false
        focusCameraOnStores(searchResults)
    }

    fun viewBookmarksOnMap() {
        showBookmarksSheet = false
        viewModel.setOnlyBookmarked(true)
        focusCameraOnStores(bookmarkedStores)
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    BackHandler(enabled = previewStore != null && selectedStore == null && !showSearchOverlay && !drawerState.isOpen) {
        viewModel.clearMapSelection()
    }

    fun activeSnackbarHostState(): SnackbarHostState = when {
        showBookmarksSheet && selectedStore == null -> bookmarksSnackbarHostState
        showListSheet && selectedStore == null -> listSnackbarHostState
        showSearchOverlay -> searchSnackbarHostState
        else -> snackbarHostState
    }

    fun showMessage(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        val targetHost = activeSnackbarHostState()
        scope.launch {
            targetHost.currentSnackbarData?.dismiss()
            val result = targetHost.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                onAction?.invoke()
            }
        }
    }

    fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
        runCatching { context.startActivity(intent) }
    }

    fun openLocationSettings() {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        runCatching { context.startActivity(intent) }
    }

    @SuppressLint("MissingPermission")
    fun fetchCurrentLocation(
        moveCamera: Boolean = true,
        silent: Boolean = false,
    ) {
        if (!silent && isLocating) return
        if (!silent) isLocating = true
        val fused = LocationServices.getFusedLocationProviderClient(context)

        fun showLocationUnavailableMessage() {
            if (!silent) {
                showMessage(
                    message = "현재 위치를 확인할 수 없습니다. 위치(GPS) 설정을 확인해 주세요.",
                    actionLabel = "위치 설정",
                    onAction = { openLocationSettings() },
                )
            }
        }

        fun fallbackCurrentLocation() {
            locationTokenSource?.cancel()
            val tokenSource = CancellationTokenSource().also { locationTokenSource = it }
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
                .addOnSuccessListener { current ->
                    if (locationTokenSource === tokenSource) locationTokenSource = null
                    if (!silent) isLocating = false
                    if (current != null) {
                        viewModel.updateUserLocation(current.latitude, current.longitude, moveCamera = moveCamera)
                    } else {
                        showLocationUnavailableMessage()
                    }
                }
                .addOnFailureListener {
                    if (locationTokenSource === tokenSource) locationTokenSource = null
                    if (!silent) isLocating = false
                    showLocationUnavailableMessage()
                }
                .addOnCanceledListener {
                    if (locationTokenSource === tokenSource) locationTokenSource = null
                    if (!silent) isLocating = false
                }
        }

        fused.lastLocation
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    if (!silent) isLocating = false
                    viewModel.updateUserLocation(loc.latitude, loc.longitude, moveCamera = moveCamera)
                } else {
                    fallbackCurrentLocation()
                }
            }
            .addOnFailureListener {
                fallbackCurrentLocation()
            }
            .addOnCanceledListener {
                if (!silent) isLocating = false
            }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) {
            fetchCurrentLocation(moveCamera = pendingMoveCameraAfterPermission, silent = false)
        } else {
            showMessage(
                message = "내 주변 사용처를 찾으려면 위치 권한이 필요합니다.",
                actionLabel = "설정 열기",
                onAction = { openAppSettings() },
            )
        }
    }

    fun requestMyLocation(moveCamera: Boolean = true) {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED) {
            fetchCurrentLocation(moveCamera = moveCamera, silent = false)
        } else {
            pendingMoveCameraAfterPermission = moveCamera
            locationLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }

    // 이미 위치 권한이 허용된 사용자는 앱 진입 시 내 위치를 조용히 조회해 거리 표시·가까운 순 정렬을 즉시 활성화
    LaunchedEffect(Unit) {
        if (userLocation == null) {
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
            val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED) {
                fetchCurrentLocation(moveCamera = false, silent = true)
            }
        }
    }

    // 백그라운드/메뉴 동기화 완료 알림을 메인 화면 스낵바로 안내 (이용 안내 시트가 열려 있으면 시트 배너로 표시)
    LaunchedEffect(syncNoticeMessage, showGuideSheet) {
        val notice = syncNoticeMessage ?: return@LaunchedEffect
        if (!showGuideSheet) {
            showMessage(notice)
        }
        viewModel.consumeSyncNoticeMessage()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            AppMenuDrawer(
                bookmarkCount = bookmarkCount,
                cardIssuer = defaultCardIssuer,
                themeMode = themeMode,
                externalMapPref = externalMapPref,
                syncVersion = syncMetadata.version,
                lastSyncedAtMillis = syncMetadata.lastSyncedAtMillis,
                totalStoreCount = datasetStats.totalCount,
                isSyncing = isSyncing,
                onSelectCardIssuer = { viewModel.setDefaultCardIssuer(it) },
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
                onRequestSync = {
                    scope.launch { drawerState.close() }
                    viewModel.requestRemoteSync(force = true)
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
                selectedStore = highlightedStore,
                userLocation = userLocation,
                initialCameraPosition = lastCameraPosition,
                pendingCameraCommand = pendingCamera,
                onCameraCommandConsumed = { viewModel.consumeCameraCommand(it) },
                pendingZoomCommand = pendingZoom,
                onZoomCommandConsumed = { viewModel.consumeZoomCommand(it) },
                onCameraIdle = { b, z, c -> viewModel.onCameraIdle(b, z, c) },
                onSigunguBadgeClick = { agg -> viewModel.moveCameraTo(agg.centerLat, agg.centerLng, 13.5) },
                onStorePinClick = { store -> viewModel.selectPreviewStore(store) },
                onBuildingGroupClick = { group -> viewModel.selectBuildingGroup(group) },
                onMapClick = { viewModel.clearMapSelection() },
                onOpenSearch = { openSearchOverlay() },
                modifier = Modifier.fillMaxSize(),
            )

            // 상단 검색바 + 동기화 진행 표시 + 공지 배너 + 카드사/시군/즐겨찾기/업종 필터
            val activePreview = previewStore
            val isCompactHeight = LocalConfiguration.current.screenHeightDp < 520
            val hideTopOverlayExtras = isCompactHeight && activePreview != null && selectedStore == null

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = if (isCompactHeight) 6.dp else 10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 4.dp,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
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
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable { openSearchOverlay() }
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
                            if (deadlineInfo.isUrgent) {
                                Surface(
                                    onClick = { showGuideSheet = true },
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = "마감 ${deadlineInfo.badgeText}, 이용 안내 열기"
                                        }
                                        .padding(end = 4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = deadlineInfo.badgeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            } else {
                                IconButton(onClick = { showGuideSheet = true }) {
                                    Icon(
                                        Icons.Outlined.Info,
                                        contentDescription = "이용 안내",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }

                        if (isSyncing) {
                            if (syncProgress.isIndeterminate) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp),
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = { syncProgress.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp),
                                )
                            }
                        }
                    }
                }

                // 메뉴에서 수동 동기화 실행 시 메인 화면 진행 상태 배너 표시
                AnimatedVisibility(
                    visible = isSyncing && isManualSyncing && !showGuideSheet && !hideTopOverlayExtras,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.95f),
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = syncProgress.message.ifBlank { "최신 사용처 데이터를 동기화하는 중..." },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 가로 모드·저높이 화면에서 프리뷰 카드가 열려 있으면 공지 배너와 2줄 필터를 접어 겹침 방지
                AnimatedVisibility(
                    visible = !hideTopOverlayExtras,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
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
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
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
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(vertical = 6.dp),
                                    )
                                    IconButton(onClick = { bannerDismissed = true }) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "공지 닫기",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // 지도·스카이뷰 위에서도 선명하게 보이도록 불투명/반투명 Surface 칩 스타일 적용
                        val mapChipColors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            labelColor = MaterialTheme.colorScheme.onSurface,
                            iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        val mapChipElevation = FilterChipDefaults.elevatedFilterChipElevation(elevation = 2.dp)
                        val mapChipBorder = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = false,
                            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f),
                        )

                        // 1줄: (활성 시 초기화) + 카드사 필터 + 시·군 선택 + 즐겨찾기만 보기
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (hasActiveFilters) {
                                AssistChip(
                                    onClick = { viewModel.resetAllFilters() },
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                        labelColor = MaterialTheme.colorScheme.onSurface,
                                        leadingIconContentColor = MaterialTheme.colorScheme.primary,
                                    ),
                                    elevation = AssistChipDefaults.elevatedAssistChipElevation(elevation = 2.dp),
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.RestartAlt,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = { Text("초기화") },
                                )
                            }

                            CardIssuerFilterChip(
                                selectedIssuer = cardIssuer,
                                onSelectIssuer = { viewModel.selectCardIssuer(it) },
                                colors = mapChipColors,
                                elevation = mapChipElevation,
                                border = if (cardIssuer != CardIssuerFilter.ALL) null else mapChipBorder,
                            )

                            val sigunguSelected = selectedSigungu != null
                            FilterChip(
                                selected = sigunguSelected,
                                onClick = { showSigunguSheet = true },
                                colors = mapChipColors,
                                elevation = mapChipElevation,
                                border = if (sigunguSelected) null else mapChipBorder,
                                label = { Text(selectedSigungu ?: "전남 22개 시·군") },
                                trailingIcon = {
                                    Icon(
                                        Icons.Outlined.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )

                            FilterChip(
                                selected = onlyBookmarked,
                                onClick = { viewModel.toggleOnlyBookmarked() },
                                colors = mapChipColors,
                                elevation = mapChipElevation,
                                border = if (onlyBookmarked) null else mapChipBorder,
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (onlyBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                },
                                label = {
                                    Text(if (bookmarkCount > 0) "즐겨찾기 ($bookmarkCount)" else "즐겨찾기")
                                },
                            )
                        }

                        // 2줄: 8개 업종 필터 칩
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val allCatsSelected = selectedCategories.isEmpty()
                            FilterChip(
                                selected = allCatsSelected,
                                onClick = { viewModel.clearCategories() },
                                colors = mapChipColors,
                                elevation = mapChipElevation,
                                border = if (allCatsSelected) null else mapChipBorder,
                                label = { Text("전체 업종") },
                            )
                            StoreCategory.entries.forEach { cat ->
                                val catSelected = cat in selectedCategories
                                FilterChip(
                                    selected = catSelected,
                                    onClick = { viewModel.toggleCategory(cat) },
                                    colors = mapChipColors,
                                    elevation = mapChipElevation,
                                    border = if (catSelected) null else mapChipBorder,
                                    leadingIcon = {
                                        Icon(cat.icon, contentDescription = null, modifier = Modifier.size(15.dp))
                                    },
                                    label = { Text(cat.shortLabel) },
                                )
                            }
                        }
                    }
                }
            }

            // 하단 통합 오버레이 (우측 지도 컨트롤 + 스낵바 + 0건 안내 배너 + 프리뷰 카드/목록 FAB)
            // 가변 높이 콘텐츠(경고 문구, 2줄 뱃지, 큰 글꼴) 및 가로/저높이 화면에서도 겹치지 않도록 동적 배치
            val isSkyview = mapVisualStyle == MapVisualStyle.SKYVIEW
            val hasUserLocation = userLocation != null
            val inactiveFabContainer = MaterialTheme.colorScheme.surface
            val inactiveFabContent = MaterialTheme.colorScheme.onSurface
            val showZoomControls = activePreview == null && !isCompactHeight

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
                val skyviewFab: @Composable () -> Unit = {
                    SmallFloatingActionButton(
                        onClick = { viewModel.toggleMapVisualStyle() },
                        containerColor = if (isSkyview) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            inactiveFabContainer
                        },
                        contentColor = if (isSkyview) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            inactiveFabContent
                        },
                    ) {
                        Icon(
                            Icons.Outlined.Layers,
                            contentDescription = if (isSkyview) "일반 지도로 전환" else "스카이뷰로 전환",
                        )
                    }
                }
                val myLocationFab: @Composable () -> Unit = {
                    SmallFloatingActionButton(
                        onClick = { requestMyLocation() },
                        containerColor = if (hasUserLocation) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            inactiveFabContainer
                        },
                        contentColor = if (hasUserLocation) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            inactiveFabContent
                        },
                    ) {
                        if (isLocating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = if (hasUserLocation) Icons.Outlined.MyLocation else Icons.Outlined.LocationSearching,
                                contentDescription = "내 위치",
                            )
                        }
                    }
                }

                if (isCompactHeight) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(end = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        skyviewFab()
                        myLocationFab()
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(end = 12.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        skyviewFab()
                        if (showZoomControls) {
                            SmallFloatingActionButton(
                                onClick = { viewModel.stepZoom(+1) },
                                containerColor = inactiveFabContainer,
                                contentColor = inactiveFabContent,
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = "확대")
                            }
                            SmallFloatingActionButton(
                                onClick = { viewModel.stepZoom(-1) },
                                containerColor = inactiveFabContainer,
                                contentColor = inactiveFabContent,
                            ) {
                                Icon(Icons.Outlined.Remove, contentDescription = "축소")
                            }
                        }
                        myLocationFab()
                    }
                }

                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                )

                if (lastCameraPosition != null && storesInBounds.isEmpty() && activePreview == null && selectedStore == null) {
                    EmptyMapAreaBanner(
                        hasActiveFilters = hasActiveFilters,
                        ungeocodedCount = ungeocodedCount,
                        onResetFilters = { viewModel.resetAllFilters() },
                        onMoveToOverview = { viewModel.moveToJeonnamOverview() },
                        onOpenUngeocoded = { openSearchOverlay(onlyUngeocodedFilter = true) },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }

                if (activePreview != null && selectedStore == null) {
                    StorePreviewCard(
                        store = activePreview,
                        activeCardIssuer = cardIssuer,
                        externalMapPreference = externalMapPref,
                        travelMode = travelMode,
                        compact = isCompactHeight,
                        onOpenDetail = { viewModel.selectStore(activePreview) },
                        onToggleBookmark = {
                            viewModel.toggleBookmark(activePreview.id) { nowBookmarked ->
                                if (nowBookmarked) {
                                    showMessage("즐겨찾기에 추가했습니다.")
                                } else {
                                    showMessage(
                                        message = "'${activePreview.name}' 즐겨찾기를 해제했습니다.",
                                        actionLabel = "실행 취소",
                                        onAction = { viewModel.toggleBookmark(activePreview.id) },
                                    )
                                }
                            }
                        },
                        onNavigateError = { showMessage(it) },
                        onDismiss = { viewModel.clearMapSelection() },
                        modifier = Modifier.padding(
                            horizontal = 12.dp,
                            vertical = if (isCompactHeight) 6.dp else 12.dp,
                        ),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ExtendedFloatingActionButton(
                            onClick = { showListSheet = true },
                            icon = { Icon(Icons.AutoMirrored.Outlined.List, contentDescription = null) },
                            text = {
                                Text(
                                    text = "이 지역 사용처 ${storesInBounds.size}곳 (${displayMode.badgeLabel})",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    // 검색 오버레이
    if (showSearchOverlay) {
        SearchOverlayScreen(
            query = searchQuery,
            cardIssuer = cardIssuer,
            defaultCardIssuer = defaultCardIssuer,
            selectedSigungu = selectedSigungu,
            selectedCategories = selectedCategories,
            onlyUngeocoded = onlyUngeocoded,
            ungeocodedCount = ungeocodedCount,
            sortOption = sortOption,
            hasUserLocation = userLocation != null,
            isLocating = isLocating,
            snackbarHostState = searchSnackbarHostState,
            recentSearches = recentSearches,
            results = searchResults,
            storeNotes = storeNotes,
            onQueryChange = { viewModel.onSearchQueryChange(it) },
            onCommitSearch = {
                searchCommittedInOverlay = true
                viewModel.commitSearchQuery(it)
            },
            onCardIssuerChange = { viewModel.selectCardIssuer(it) },
            onOpenSigunguPicker = { showSigunguSheet = true },
            onToggleCategory = { viewModel.toggleCategory(it) },
            onClearCategories = { viewModel.clearCategories() },
            onToggleOnlyUngeocoded = { viewModel.toggleOnlyUngeocoded() },
            onChangeSortOption = { viewModel.setSortOption(it) },
            onRequestLocation = { requestMyLocation(moveCamera = false) },
            onResetExtraFilters = { viewModel.resetExtraFilters() },
            onResetFilters = {
                searchCommittedInOverlay = true
                viewModel.resetAllFilters()
            },
            onSelectRecent = {
                searchCommittedInOverlay = true
                viewModel.commitSearchQuery(it)
            },
            onDeleteRecent = { viewModel.deleteRecentSearch(it) },
            onClearRecent = { viewModel.clearRecentSearches() },
            onSelectStore = { store ->
                searchCommittedInOverlay = true
                viewModel.commitSearchQuery(searchQuery)
                viewModel.selectStore(store, moveCamera = store.hasLocation)
            },
            onViewResultsOnMap = { viewSearchResultsOnMap() },
            onToggleBookmark = { id, onResult -> viewModel.toggleBookmark(id, onResult) },
            onClose = {
                if (!searchCommittedInOverlay) {
                    viewModel.onSearchQueryChange(searchQueryBeforeOverlay)
                }
                viewModel.setOnlyUngeocoded(false)
                showSearchOverlay = false
            },
        )
    }

    // 전남 22개 시·군 선택 바텀시트
    if (showSigunguSheet) {
        val pickerSigunguCounts = if (showSearchOverlay) searchSigunguCounts else allSigunguCounts
        SigunguPickerSheet(
            selectedSigungu = selectedSigungu,
            activeCardIssuer = cardIssuer,
            sigunguCounts = pickerSigunguCounts,
            onResetCardIssuerToAll = { viewModel.selectCardIssuer(CardIssuerFilter.ALL) },
            onSelectSigungu = { region ->
                val countForRegion = if (region != null) {
                    pickerSigunguCounts.firstOrNull { it.sigungu == region }?.count ?: 0
                } else {
                    -1
                }
                viewModel.selectSigungu(region)
                showSigunguSheet = false
                if (region != null && countForRegion == 0 && cardIssuer != CardIssuerFilter.ALL) {
                    val regionInfo = JeonnamSigungu.findByName(region)
                    if (regionInfo != null && regionInfo.defaultIssuer != cardIssuer) {
                        val targetIssuer = regionInfo.defaultIssuer
                        showMessage(
                            message = "${region}은(는) ${targetIssuer.shortLabel} 발급 지역입니다.",
                            actionLabel = "${targetIssuer.shortLabel} 보기",
                            onAction = { viewModel.selectCardIssuer(targetIssuer) },
                        )
                    }
                }
            },
            onDismiss = { showSigunguSheet = false },
        )
    }

    // 이 지역 사용처 목록 바텀시트 (상세 시트 닫기 시 목록과 스크롤 상태 유지)
    if (showListSheet && selectedStore == null) {
        val listSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        val showScrollToTop by remember(listSheetLazyState) {
            derivedStateOf { listSheetLazyState.firstVisibleItemIndex > 3 }
        }
        val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp

        ModalBottomSheet(
            onDismissRequest = {
                showListSheet = false
                scope.launch { listSheetLazyState.scrollToItem(0) }
            },
            sheetState = listSheetState,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = {
                                val next = if (sortOption == SortOption.DISTANCE) SortOption.NAME else SortOption.DISTANCE
                                viewModel.setSortOption(next)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SwapVert,
                                contentDescription = "정렬 변경",
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(sortOption.label, style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    // 내 위치 없이 '가까운 순' 정렬일 때 안내 배너
                    if (sortOption == SortOption.DISTANCE && userLocation == null && storesInBounds.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.MyLocation,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "내 위치를 켜면 가까운 순으로 정렬됩니다.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { requestMyLocation(moveCamera = false) },
                                    enabled = !isLocating,
                                ) {
                                    if (isLocating) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("확인 중")
                                    } else {
                                        Text("내 위치 켜기")
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()
                    if (storesInBounds.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Map,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "현재 지도 영역에 조건에 맞는 사용처가 없습니다.",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "지도를 축소하거나 적용 중인 필터를 초기화해 보세요.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (hasActiveFilters) {
                                    FilledTonalButton(
                                        onClick = {
                                            viewModel.resetAllFilters()
                                            showListSheet = false
                                        },
                                    ) {
                                        Text("필터 초기화")
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        viewModel.moveToJeonnamOverview()
                                        showListSheet = false
                                    },
                                ) {
                                    Text("전남 전체 보기")
                                }
                            }
                        }
                    } else {
                        Box(modifier = Modifier.fillMaxWidth().heightIn(max = maxListHeight)) {
                            LazyColumn(state = listSheetLazyState, modifier = Modifier.fillMaxWidth()) {
                                items(storesInBounds, key = { it.id }) { store ->
                                    StoreRowItem(
                                        store = store,
                                        note = storeNotes[store.id],
                                        onClick = { viewModel.selectStore(store, moveCamera = false) },
                                        onToggleBookmark = {
                                            viewModel.toggleBookmark(store.id) { nowBookmarked ->
                                                scope.launch {
                                                    listSnackbarHostState.currentSnackbarData?.dismiss()
                                                    if (nowBookmarked) {
                                                        listSnackbarHostState.showSnackbar(
                                                            message = "즐겨찾기에 추가했습니다.",
                                                            duration = SnackbarDuration.Short,
                                                        )
                                                    } else {
                                                        val result = listSnackbarHostState.showSnackbar(
                                                            message = "'${store.name}' 즐겨찾기를 해제했습니다.",
                                                            actionLabel = "실행 취소",
                                                            duration = SnackbarDuration.Short,
                                                        )
                                                        if (result == SnackbarResult.ActionPerformed) {
                                                            viewModel.toggleBookmark(store.id)
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                    )
                                    HorizontalDivider()
                                }
                            }
                            if (showScrollToTop) {
                                SmallFloatingActionButton(
                                    onClick = { scope.launch { listSheetLazyState.animateScrollToItem(0) } },
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(16.dp),
                                ) {
                                    Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "맨 위로 이동")
                                }
                            }
                        }
                    }
                }
                SnackbarHost(
                    hostState = listSnackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }

    // 동일 건물 묶음 핀 선택 시트 (상세 시트 닫기 시 목록과 스크롤 유지 + 건물 대표 주소 표시)
    selectedBuildingGroup?.takeIf { selectedStore == null }?.let { group ->
        val buildingSnackbarHostState = remember { SnackbarHostState() }
        ModalBottomSheet(
            onDismissRequest = {
                viewModel.selectBuildingGroup(null)
                scope.launch { buildingGroupLazyState.scrollToItem(0) }
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "같은 위치 사용처 ${group.stores.size}곳",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        val groupAddress = group.primaryStore.address.ifBlank { group.primaryStore.sigungu }
                        if (groupAddress.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = groupAddress,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    HorizontalDivider()
                    LazyColumn(
                        state = buildingGroupLazyState,
                        modifier = Modifier.heightIn(max = 400.dp),
                    ) {
                        items(group.stores, key = { it.id }) { store ->
                            StoreRowItem(
                                store = store,
                                note = storeNotes[store.id],
                                onClick = { viewModel.selectStore(store, moveCamera = false) },
                                onToggleBookmark = {
                                    viewModel.toggleBookmark(store.id) { nowBookmarked ->
                                        scope.launch {
                                            buildingSnackbarHostState.currentSnackbarData?.dismiss()
                                            if (nowBookmarked) {
                                                buildingSnackbarHostState.showSnackbar(
                                                    message = "즐겨찾기에 추가했습니다.",
                                                    duration = SnackbarDuration.Short,
                                                )
                                            } else {
                                                val result = buildingSnackbarHostState.showSnackbar(
                                                    message = "'${store.name}' 즐겨찾기를 해제했습니다.",
                                                    actionLabel = "실행 취소",
                                                    duration = SnackbarDuration.Short,
                                                )
                                                if (result == SnackbarResult.ActionPerformed) {
                                                    viewModel.toggleBookmark(store.id)
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                }
                SnackbarHost(
                    hostState = buildingSnackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }

    // 매장 상세 시트
    val hasParentListContext =
        showSearchOverlay || showListSheet || showBookmarksSheet || selectedBuildingGroup != null
    selectedStore?.let { store ->
        StoreDetailSheet(
            store = store,
            note = storeNotes[store.id].orEmpty(),
            activeCardIssuer = cardIssuer,
            externalMapPreference = externalMapPref,
            travelMode = travelMode,
            onTravelModeChange = { viewModel.setTravelMode(it) },
            onToggleBookmark = { onResult -> viewModel.toggleBookmark(store.id, onResult) },
            onSaveNote = { viewModel.saveStoreNote(store.id, it) },
            onViewOnMap = if (hasParentListContext && store.hasLocation) {
                {
                    if (showSearchOverlay && !store.isBookmarked) {
                        viewModel.setOnlyBookmarked(false)
                    }
                    showSearchOverlay = false
                    showListSheet = false
                    showBookmarksSheet = false
                    scope.launch {
                        listSheetLazyState.scrollToItem(0)
                        bookmarksLazyState.scrollToItem(0)
                    }
                    viewModel.selectBuildingGroup(null)
                    viewModel.selectStore(null)
                    viewModel.selectPreviewStore(store, moveCamera = true)
                }
            } else {
                null
            },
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

    // 즐겨찾기 시트 (상세 시트 닫기 시 목록과 스크롤 상태 유지)
    if (showBookmarksSheet && selectedStore == null) {
        BookmarksSheet(
            stores = bookmarkedStores,
            storeNotes = storeNotes,
            sortOption = bookmarkSortOption,
            hasUserLocation = userLocation != null,
            isLocating = isLocating,
            listState = bookmarksLazyState,
            snackbarHostState = bookmarksSnackbarHostState,
            onChangeSortOption = { viewModel.setBookmarkSortOption(it) },
            onRequestLocation = { requestMyLocation(moveCamera = false) },
            onViewBookmarksOnMap = { viewBookmarksOnMap() },
            onSelectStore = { store -> viewModel.selectStore(store, moveCamera = false) },
            onToggleBookmark = { id, onResult -> viewModel.toggleBookmark(id, onResult) },
            onDismiss = {
                showBookmarksSheet = false
                scope.launch { bookmarksLazyState.scrollToItem(0) }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyMapAreaBanner(
    hasActiveFilters: Boolean,
    ungeocodedCount: Int,
    onResetFilters: () -> Unit,
    onMoveToOverview: () -> Unit,
    onOpenUngeocoded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 4.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "현재 지도 영역에 조건에 맞는 사용처가 없습니다.",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasActiveFilters) {
                    FilledTonalButton(
                        onClick = onResetFilters,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            Icons.Outlined.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("필터 초기화", style = MaterialTheme.typography.labelMedium)
                    }
                }
                OutlinedButton(
                    onClick = onMoveToOverview,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        Icons.Outlined.Map,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("전남 전체 보기", style = MaterialTheme.typography.labelMedium)
                }
                if (ungeocodedCount > 0) {
                    OutlinedButton(
                        onClick = onOpenUngeocoded,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            Icons.Outlined.LocationOff,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("위치 미확인 ${ungeocodedCount}곳", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorePreviewCard(
    store: Store,
    activeCardIssuer: CardIssuerFilter,
    externalMapPreference: ExternalMapPreference,
    travelMode: TravelMode,
    compact: Boolean = false,
    onOpenDetail: () -> Unit,
    onToggleBookmark: () -> Unit,
    onNavigateError: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showMapChooser by remember(store.id) { mutableStateOf(false) }
    val isCardMismatch = when (activeCardIssuer) {
        CardIssuerFilter.GWANGJU_BANK -> !store.supportGwangju
        CardIssuerFilter.NH_CARD -> !store.supportNh
        CardIssuerFilter.ALL -> false
    }
    val actionLabel = when {
        store.hasLocation && externalMapPreference == ExternalMapPreference.KAKAO -> "카카오맵 (${travelMode.label})"
        store.hasLocation && externalMapPreference == ExternalMapPreference.NAVER -> "네이버 (${travelMode.label})"
        store.hasLocation -> "길찾기 (${travelMode.label})"
        externalMapPreference == ExternalMapPreference.KAKAO -> "카카오맵 검색"
        externalMapPreference == ExternalMapPreference.NAVER -> "네이버 검색"
        else -> "지도 검색"
    }

    ElevatedCard(
        onClick = onOpenDetail,
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .let { base -> if (compact) base.heightIn(max = 188.dp).verticalScroll(rememberScrollState()) else base }
                .padding(
                    horizontal = if (compact) 12.dp else 16.dp,
                    vertical = if (compact) 8.dp else 12.dp,
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = store.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onToggleBookmark) {
                    Icon(
                        imageVector = if (store.isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = if (store.isBookmarked) "즐겨찾기 해제" else "즐겨찾기 추가",
                        tint = if (store.isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "미리보기 닫기",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CategoryBadge(category = store.category)
                CardSupportBadge(store = store)
                val distText = DistanceCalculator.formatDistance(store.distanceMeters)
                if (distText.isNotEmpty()) {
                    Text(
                        text = distText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
            }

            Spacer(modifier = Modifier.height(if (compact) 4.dp else 6.dp))
            Text(
                text = store.address.ifBlank { store.sigungu },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (isCardMismatch) {
                Spacer(modifier = Modifier.height(if (compact) 4.dp else 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "선택된 ${activeCardIssuer.shortLabel}로는 결제가 제한될 수 있습니다.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.height(if (compact) 6.dp else 10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Button(
                        onClick = {
                            if (externalMapPreference == ExternalMapPreference.BOTH) {
                                showMapChooser = true
                            } else if (store.hasLocation) {
                                ExternalMapIntents.openDirectionsWithPreference(
                                    context = context,
                                    store = store,
                                    preference = externalMapPreference,
                                    travelMode = travelMode,
                                    onError = onNavigateError,
                                )
                            } else if (externalMapPreference == ExternalMapPreference.NAVER) {
                                ExternalMapIntents.openNaverPlaceSearch(
                                    context = context,
                                    store = store,
                                    onError = onNavigateError,
                                )
                            } else {
                                ExternalMapIntents.openKakaoPlaceSearch(
                                    context = context,
                                    store = store,
                                    onError = onNavigateError,
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = if (store.hasLocation) Icons.Outlined.Directions else Icons.Outlined.Search,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = actionLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(
                        expanded = showMapChooser,
                        onDismissRequest = { showMapChooser = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (store.hasLocation) "카카오맵으로 길찾기" else "카카오맵에서 검색") },
                            onClick = {
                                showMapChooser = false
                                if (store.hasLocation) {
                                    ExternalMapIntents.openKakaoDirections(
                                        context = context,
                                        store = store,
                                        travelMode = travelMode,
                                        onError = onNavigateError,
                                    )
                                } else {
                                    ExternalMapIntents.openKakaoPlaceSearch(
                                        context = context,
                                        store = store,
                                        onError = onNavigateError,
                                    )
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(if (store.hasLocation) "네이버 지도로 길찾기" else "네이버 지도에서 검색") },
                            onClick = {
                                showMapChooser = false
                                if (store.hasLocation) {
                                    ExternalMapIntents.openNaverDirections(
                                        context = context,
                                        store = store,
                                        travelMode = travelMode,
                                        onError = onNavigateError,
                                    )
                                } else {
                                    ExternalMapIntents.openNaverPlaceSearch(
                                        context = context,
                                        store = store,
                                        onError = onNavigateError,
                                    )
                                }
                            },
                        )
                    }
                }
                if (!store.phone.isNullOrBlank()) {
                    OutlinedIconButton(
                        onClick = {
                            ExternalMapIntents.dialPhone(
                                context = context,
                                phone = store.phone,
                                onError = onNavigateError,
                            )
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Phone,
                            contentDescription = "전화 걸기",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                OutlinedButton(
                    onClick = onOpenDetail,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("상세 보기", maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SigunguPickerSheet(
    selectedSigungu: String?,
    activeCardIssuer: CardIssuerFilter,
    sigunguCounts: List<SigunguAggregate>,
    onResetCardIssuerToAll: () -> Unit,
    onSelectSigungu: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val countByName = remember(sigunguCounts) { sigunguCounts.associate { it.sigungu to it.count } }
    val totalCount = remember(sigunguCounts) { sigunguCounts.sumOf { it.count } }
    val cityRegions = remember { JeonnamSigungu.regions.filter { it.defaultIssuer == CardIssuerFilter.GWANGJU_BANK } }
    val countyRegions = remember { JeonnamSigungu.regions.filter { it.defaultIssuer == CardIssuerFilter.NH_CARD } }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = "전남 22개 시·군 선택",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "현재 필터 기준 지도 표시 사용처 수를 함께 보여드립니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (activeCardIssuer != CardIssuerFilter.ALL) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreditCard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "${activeCardIssuer.shortLabel} 필터 적용 중이라 다른 카드사 지역은 0곳으로 표시됩니다.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onResetCardIssuerToAll) {
                            Text("전체 카드")
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            FilterChip(
                selected = selectedSigungu == null,
                onClick = { onSelectSigungu(null) },
                label = { Text("전체 시·군 (${totalCount}곳)") },
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "시 지역 · 광주은행 체크카드 (${cityRegions.size}개 시)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                cityRegions.forEach { region ->
                    val count = countByName[region.name] ?: 0
                    FilterChip(
                        selected = selectedSigungu == region.name,
                        onClick = { onSelectSigungu(region.name) },
                        label = { Text("${region.name} ($count)") },
                        modifier = Modifier.alpha(if (count > 0 || selectedSigungu == region.name) 1f else 0.55f),
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "군 지역 · NH농협카드 (${countyRegions.size}개 군)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                countyRegions.forEach { region ->
                    val count = countByName[region.name] ?: 0
                    FilterChip(
                        selected = selectedSigungu == region.name,
                        onClick = { onSelectSigungu(region.name) },
                        label = { Text("${region.name} ($count)") },
                        modifier = Modifier.alpha(if (count > 0 || selectedSigungu == region.name) 1f else 0.55f),
                    )
                }
            }
        }
    }
}
