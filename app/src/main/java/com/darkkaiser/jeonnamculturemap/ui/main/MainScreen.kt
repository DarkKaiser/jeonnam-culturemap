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
import androidx.compose.material.icons.outlined.LocationSearching
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MyLocation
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
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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

    val storesInBounds by viewModel.storesInBounds.collectAsStateWithLifecycle()
    val sigunguCounts by viewModel.sigunguCounts.collectAsStateWithLifecycle()
    val allSigunguCounts by viewModel.allSigunguCounts.collectAsStateWithLifecycle()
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
    val syncStatusMessage by viewModel.syncStatusMessage.collectAsStateWithLifecycle()
    val isSyncStatusError by viewModel.isSyncStatusError.collectAsStateWithLifecycle()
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

    val deadlineInfo = remember(policyInfo.deadlineDate) {
        CultureCardDeadlineCalculator.calculate(policyInfo.deadlineDate)
    }

    val hasActiveFilters = searchQuery.isNotBlank() ||
        selectedCategories.isNotEmpty() ||
        selectedSigungu != null ||
        cardIssuer != defaultCardIssuer ||
        onlyBookmarked ||
        onlyUngeocoded

    fun openSearchOverlay() {
        searchQueryBeforeOverlay = searchQuery
        searchCommittedInOverlay = false
        showSearchOverlay = true
    }

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    BackHandler(enabled = previewStore != null && selectedStore == null && !showSearchOverlay && !drawerState.isOpen) {
        viewModel.clearMapSelection()
    }

    fun showMessage(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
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

    @SuppressLint("MissingPermission")
    fun fetchCurrentLocation() {
        if (isLocating) return
        isLocating = true
        val fused = LocationServices.getFusedLocationProviderClient(context)

        fun fallbackCurrentLocation() {
            val tokenSource = CancellationTokenSource()
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
                .addOnSuccessListener { current ->
                    isLocating = false
                    if (current != null) {
                        viewModel.updateUserLocation(current.latitude, current.longitude, moveCamera = true)
                    } else {
                        showMessage("현재 위치를 확인할 수 없습니다. 위치(GPS) 설정을 확인해 주세요.")
                    }
                }
                .addOnFailureListener {
                    isLocating = false
                    showMessage("현재 위치를 확인할 수 없습니다. 위치(GPS) 설정을 확인해 주세요.")
                }
        }

        fused.lastLocation
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    isLocating = false
                    viewModel.updateUserLocation(loc.latitude, loc.longitude, moveCamera = true)
                } else {
                    fallbackCurrentLocation()
                }
            }
            .addOnFailureListener {
                fallbackCurrentLocation()
            }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.any { it }) {
            fetchCurrentLocation()
        } else {
            showMessage(
                message = "내 주변 사용처를 찾으려면 위치 권한이 필요합니다.",
                actionLabel = "설정 열기",
                onAction = { openAppSettings() },
            )
        }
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
                cardIssuer = defaultCardIssuer,
                themeMode = themeMode,
                externalMapPref = externalMapPref,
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

            // 상단 검색바 + 공지 배너 + 카드사/시군/즐겨찾기/업종 필터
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
                                modifier = Modifier.padding(end = 4.dp),
                            ) {
                                Text(
                                    text = deadlineInfo.badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                )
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

                    CardIssuerFilter.entries.forEach { issuer ->
                        val isSelected = cardIssuer == issuer
                        FilterChip(
                            selected = isSelected,
                            onClick = { viewModel.selectCardIssuer(issuer) },
                            colors = mapChipColors,
                            elevation = mapChipElevation,
                            border = if (isSelected) null else mapChipBorder,
                            leadingIcon = if (issuer != CardIssuerFilter.ALL) {
                                { Icon(Icons.Outlined.CreditCard, contentDescription = null, modifier = Modifier.size(15.dp)) }
                            } else null,
                            label = { Text(issuer.shortLabel) },
                        )
                    }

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

            // 우측 지도 컨트롤 버튼 (상단 필터·배너 비겹침 및 엄지 도달성 확보를 위해 하단 기준 배치)
            val isSkyview = mapVisualStyle == MapVisualStyle.SKYVIEW
            val hasUserLocation = userLocation != null
            val inactiveFabContainer = MaterialTheme.colorScheme.surface
            val inactiveFabContent = MaterialTheme.colorScheme.onSurface
            val controlsBottomPadding = if (previewStore != null) 188.dp else 92.dp
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 12.dp, bottom = controlsBottomPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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

            // 스낵바 호스트 (하단 버튼/프리뷰 카드 위)
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (previewStore != null) 184.dp else 84.dp, start = 12.dp, end = 12.dp),
            )

            // 하단 컴팩트 요약 프리뷰 카드(핀 선택 시) 또는 사용처 목록 열기 FAB
            val activePreview = previewStore
            if (activePreview != null && selectedStore == null) {
                StorePreviewCard(
                    store = activePreview,
                    activeCardIssuer = cardIssuer,
                    externalMapPreference = externalMapPref,
                    travelMode = travelMode,
                    onOpenDetail = { viewModel.selectStore(activePreview) },
                    onToggleBookmark = {
                        viewModel.toggleBookmark(activePreview.id) { nowBookmarked ->
                            showMessage(if (nowBookmarked) "즐겨찾기에 추가했습니다." else "즐겨찾기에서 해제했습니다.")
                        }
                    },
                    onNavigateError = { showMessage(it) },
                    onDismiss = { viewModel.clearMapSelection() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                )
            } else {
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
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                )
            }
        }
    }

    // 검색 오버레이
    if (showSearchOverlay) {
        SearchOverlayScreen(
            query = searchQuery,
            cardIssuer = cardIssuer,
            selectedSigungu = selectedSigungu,
            selectedCategories = selectedCategories,
            onlyUngeocoded = onlyUngeocoded,
            ungeocodedCount = ungeocodedCount,
            recentSearches = recentSearches,
            results = searchResults,
            storeNotes = storeNotes,
            onQueryChange = { viewModel.onSearchQueryChange(it) },
            onCommitSearch = {
                searchCommittedInOverlay = true
                viewModel.commitSearchQuery(it)
            },
            onCardIssuerChange = { viewModel.selectCardIssuer(it) },
            onClearSigungu = { viewModel.selectSigungu(null) },
            onToggleCategory = { viewModel.toggleCategory(it) },
            onToggleOnlyUngeocoded = { viewModel.toggleOnlyUngeocoded() },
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
            onToggleBookmark = { viewModel.toggleBookmark(it) },
            onClose = {
                if (!searchCommittedInOverlay) {
                    viewModel.onSearchQueryChange(searchQueryBeforeOverlay)
                }
                showSearchOverlay = false
            },
        )
    }

    // 전남 22개 시·군 선택 바텀시트
    if (showSigunguSheet) {
        SigunguPickerSheet(
            selectedSigungu = selectedSigungu,
            sigunguCounts = allSigunguCounts,
            onSelectSigungu = { region ->
                viewModel.selectSigungu(region)
                showSigunguSheet = false
            },
            onDismiss = { showSigunguSheet = false },
        )
    }

    // 이 지역 사용처 목록 바텀시트
    if (showListSheet) {
        val listSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        val listLazyState = rememberLazyListState()
        val showScrollToTop by remember { derivedStateOf { listLazyState.firstVisibleItemIndex > 3 } }
        val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp

        ModalBottomSheet(
            onDismissRequest = { showListSheet = false },
            sheetState = listSheetState,
        ) {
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
                                onClick = {
                                    showListSheet = false
                                    requestMyLocation()
                                },
                            ) {
                                Text("내 위치 켜기")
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
                        LazyColumn(state = listLazyState, modifier = Modifier.fillMaxWidth()) {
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
                        if (showScrollToTop) {
                            SmallFloatingActionButton(
                                onClick = { scope.launch { listLazyState.animateScrollToItem(0) } },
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
            activeCardIssuer = cardIssuer,
            externalMapPreference = externalMapPref,
            travelMode = travelMode,
            onTravelModeChange = { viewModel.setTravelMode(it) },
            onToggleBookmark = { onResult -> viewModel.toggleBookmark(store.id, onResult) },
            onSaveNote = { viewModel.saveStoreNote(store.id, it) },
            onViewOnMap = if (showSearchOverlay && store.hasLocation) {
                {
                    showSearchOverlay = false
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

    // 즐겨찾기 시트
    if (showBookmarksSheet) {
        BookmarksSheet(
            stores = bookmarkedStores,
            storeNotes = storeNotes,
            sortOption = bookmarkSortOption,
            hasUserLocation = userLocation != null,
            onChangeSortOption = { viewModel.setBookmarkSortOption(it) },
            onRequestLocation = {
                showBookmarksSheet = false
                requestMyLocation()
            },
            onSelectStore = { store ->
                showBookmarksSheet = false
                viewModel.selectStore(store, moveCamera = true)
            },
            onToggleBookmark = { viewModel.toggleBookmark(it) },
            onDismiss = { showBookmarksSheet = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorePreviewCard(
    store: Store,
    activeCardIssuer: CardIssuerFilter,
    externalMapPreference: ExternalMapPreference,
    travelMode: TravelMode,
    onOpenDetail: () -> Unit,
    onToggleBookmark: () -> Unit,
    onNavigateError: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isCardMismatch = when (activeCardIssuer) {
        CardIssuerFilter.GWANGJU_BANK -> !store.supportGwangju
        CardIssuerFilter.NH_CARD -> !store.supportNh
        CardIssuerFilter.ALL -> false
    }

    ElevatedCard(
        onClick = onOpenDetail,
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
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

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = store.address.ifBlank { store.sigungu },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (isCardMismatch) {
                Spacer(modifier = Modifier.height(6.dp))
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

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (store.hasLocation) {
                            ExternalMapIntents.openDirectionsWithPreference(
                                context = context,
                                store = store,
                                preference = externalMapPreference,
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
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Directions, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (store.hasLocation) "길찾기 (${travelMode.label})" else "지도 검색",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
    sigunguCounts: List<SigunguAggregate>,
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
