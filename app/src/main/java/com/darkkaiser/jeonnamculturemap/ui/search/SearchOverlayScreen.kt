package com.darkkaiser.jeonnamculturemap.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.SortOption
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.ui.common.CardIssuerFilterChip
import com.darkkaiser.jeonnamculturemap.ui.common.StoreRowItem
import com.darkkaiser.jeonnamculturemap.ui.detail.icon
import kotlinx.coroutines.launch

@Composable
fun SearchOverlayScreen(
    query: String,
    cardIssuer: CardIssuerFilter,
    defaultCardIssuer: CardIssuerFilter,
    selectedSigungu: String?,
    selectedCategories: Set<StoreCategory>,
    onlyUngeocoded: Boolean,
    ungeocodedCount: Int,
    sortOption: SortOption,
    hasUserLocation: Boolean,
    isLocating: Boolean = false,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    recentSearches: List<String>,
    results: List<Store>,
    storeNotes: Map<String, String>,
    onQueryChange: (String) -> Unit,
    onCommitSearch: (String) -> Unit,
    onCardIssuerChange: (CardIssuerFilter) -> Unit,
    onOpenSigunguPicker: () -> Unit,
    onToggleCategory: (StoreCategory) -> Unit,
    onClearCategories: () -> Unit,
    onToggleOnlyUngeocoded: () -> Unit,
    onChangeSortOption: (SortOption) -> Unit,
    onRequestLocation: () -> Unit,
    onResetExtraFilters: () -> Unit,
    onResetFilters: () -> Unit,
    onSelectRecent: (String) -> Unit,
    onDeleteRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onSelectStore: (Store) -> Unit,
    onViewResultsOnMap: () -> Unit,
    onToggleBookmark: (String, ((Boolean) -> Unit)?) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val showScrollToTop by remember { derivedStateOf { listState.firstVisibleItemIndex > 3 } }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            keyboardController?.hide()
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(query, cardIssuer, selectedSigungu, selectedCategories, onlyUngeocoded, sortOption) {
        if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
            listState.scrollToItem(0)
        }
    }

    val hasCardIssuerOverride = cardIssuer != defaultCardIssuer
    val hasActiveExtraFilters =
        selectedSigungu != null || selectedCategories.isNotEmpty() || onlyUngeocoded || hasCardIssuerOverride
    val hasAnyFilterOrQuery = query.isNotBlank() || hasActiveExtraFilters
    val hasMappedResults = remember(results) { results.any { it.hasLocation } }
    val showRecentSection = query.isBlank() && recentSearches.isNotEmpty()
    val deferResultsHeaderBelowRecent = showRecentSection && !hasAnyFilterOrQuery

    fun handleBookmarkToggle(store: Store) {
        onToggleBookmark(store.id) { nowBookmarked ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                if (nowBookmarked) {
                    snackbarHostState.showSnackbar(
                        message = "즐겨찾기에 추가했습니다.",
                        duration = SnackbarDuration.Short,
                    )
                } else {
                    val result = snackbarHostState.showSnackbar(
                        message = "'${store.name}' 즐겨찾기를 해제했습니다.",
                        actionLabel = "실행 취소",
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        onToggleBookmark(store.id, null)
                    }
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    keyboardController?.hide()
                    onClose()
                }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "닫기")
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("상호명, 주소, 업종 검색") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            onCommitSearch(query)
                            keyboardController?.hide()
                            focusManager.clearFocus()
                        },
                    ),
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = "지우기")
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                )
            }

            // 1줄: (활성 시 초기화) + 카드사 필터 + 시·군 선택 + 위치 미확인 사용처 필터
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasActiveExtraFilters) {
                    AssistChip(
                        onClick = onResetExtraFilters,
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text("필터 초기화") },
                    )
                }
                CardIssuerFilterChip(
                    selectedIssuer = cardIssuer,
                    onSelectIssuer = onCardIssuerChange,
                    onBeforeOpenMenu = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                    },
                )
                FilterChip(
                    selected = selectedSigungu != null,
                    onClick = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        onOpenSigunguPicker()
                    },
                    label = { Text(selectedSigungu ?: "전남 22개 시·군") },
                    trailingIcon = {
                        Icon(
                            Icons.Outlined.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                if (ungeocodedCount > 0 || onlyUngeocoded) {
                    FilterChip(
                        selected = onlyUngeocoded,
                        onClick = onToggleOnlyUngeocoded,
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.LocationOff,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                        },
                        label = { Text("위치 미확인 ($ungeocodedCount)") },
                    )
                }
            }

            // 2줄: 8개 업종 필터 칩
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = selectedCategories.isEmpty(),
                    onClick = onClearCategories,
                    label = { Text("전체 업종") },
                )
                StoreCategory.entries.forEach { category ->
                    FilterChip(
                        selected = category in selectedCategories,
                        onClick = { onToggleCategory(category) },
                        leadingIcon = {
                            Icon(
                                imageVector = category.icon,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                        },
                        label = { Text(category.shortLabel) },
                    )
                }
            }

            // 결과 요약 헤더 + 정렬 전환 + 지도에서 결과 보기
            // 초기 화면(검색어·추가 필터 없음)에 최근 검색어가 있으면 최근 검색어 아래에 헤더를 배치
            if (!deferResultsHeaderBelowRecent) {
                SearchResultsSummaryHeader(
                    resultCount = results.size,
                    isInitialBrowse = !hasAnyFilterOrQuery,
                    onlyUngeocoded = onlyUngeocoded,
                    showViewOnMap = hasMappedResults && hasAnyFilterOrQuery,
                    sortOption = sortOption,
                    onToggleSort = {
                        val next = if (sortOption == SortOption.DISTANCE) SortOption.NAME else SortOption.DISTANCE
                        onChangeSortOption(next)
                    },
                    onViewResultsOnMap = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        onViewResultsOnMap()
                    },
                )

                if (sortOption == SortOption.DISTANCE && !hasUserLocation && results.isNotEmpty() && !onlyUngeocoded) {
                    SearchLocationPromptBanner(
                        isLocating = isLocating,
                        onRequestLocation = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            onRequestLocation()
                        },
                    )
                }
            }

            HorizontalDivider()

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (results.isEmpty() && !showRecentSection) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Outlined.SearchOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(48.dp),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "조건에 맞는 사용처가 없습니다",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (hasActiveExtraFilters) {
                                    "적용 중인 시·군 또는 업종 필터를 해제하거나\n다른 검색어로 다시 찾아보세요."
                                } else {
                                    "상호명, 도로명 주소 또는 업종명으로\n다시 검색해 보세요."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            if (hasAnyFilterOrQuery) {
                                Spacer(modifier = Modifier.height(16.dp))
                                FilledTonalButton(onClick = onResetFilters) {
                                    Text("검색어 및 필터 초기화")
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        if (showRecentSection) {
                            item(key = "recent_header") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("최근 검색어", style = MaterialTheme.typography.labelLarge)
                                    TextButton(onClick = onClearRecent) { Text("전체 삭제") }
                                }
                            }
                            items(recentSearches, key = { "recent:$it" }) { term ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clickable {
                                            onSelectRecent(term)
                                            keyboardController?.hide()
                                            focusManager.clearFocus()
                                        }
                                        .padding(start = 16.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = term,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { onDeleteRecent(term) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "$term 삭제",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                            item(key = "recent_divider") {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            }
                            if (deferResultsHeaderBelowRecent) {
                                item(key = "deferred_results_header") {
                                    SearchResultsSummaryHeader(
                                        resultCount = results.size,
                                        isInitialBrowse = true,
                                        onlyUngeocoded = onlyUngeocoded,
                                        showViewOnMap = false,
                                        sortOption = sortOption,
                                        onToggleSort = {
                                            val next = if (sortOption == SortOption.DISTANCE) SortOption.NAME else SortOption.DISTANCE
                                            onChangeSortOption(next)
                                        },
                                        onViewResultsOnMap = {},
                                    )
                                    if (sortOption == SortOption.DISTANCE && !hasUserLocation && results.isNotEmpty() && !onlyUngeocoded) {
                                        SearchLocationPromptBanner(
                                            isLocating = isLocating,
                                            onRequestLocation = {
                                                keyboardController?.hide()
                                                focusManager.clearFocus()
                                                onRequestLocation()
                                            },
                                        )
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }

                        if (results.isEmpty()) {
                            item(key = "empty_results") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.SearchOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(44.dp),
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "조건에 맞는 사용처가 없습니다",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                    )
                                    if (hasAnyFilterOrQuery) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        FilledTonalButton(onClick = onResetFilters) {
                                            Text("검색어 및 필터 초기화")
                                        }
                                    }
                                }
                            }
                        } else {
                            items(results, key = { it.id }) { store ->
                                StoreRowItem(
                                    store = store,
                                    note = storeNotes[store.id],
                                    onClick = {
                                        keyboardController?.hide()
                                        onSelectStore(store)
                                    },
                                    onToggleBookmark = { handleBookmarkToggle(store) },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                    if (showScrollToTop) {
                        SmallFloatingActionButton(
                            onClick = { scope.launch { listState.animateScrollToItem(0) } },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .navigationBarsPadding()
                                .padding(16.dp),
                        ) {
                            Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "맨 위로 이동")
                        }
                    }
                }
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchResultsSummaryHeader(
    resultCount: Int,
    isInitialBrowse: Boolean,
    onlyUngeocoded: Boolean,
    showViewOnMap: Boolean,
    sortOption: SortOption,
    onToggleSort: () -> Unit,
    onViewResultsOnMap: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val countLabel = when {
            isInitialBrowse && resultCount >= 200 -> "전체 사용처 (상위 200곳)"
            isInitialBrowse -> "전체 사용처 ${resultCount}곳"
            resultCount >= 200 -> "검색 결과 상위 200곳"
            else -> "검색 결과 ${resultCount}곳"
        }
        Text(
            text = countLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 6.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (!onlyUngeocoded && resultCount > 1) {
                TextButton(
                    onClick = onToggleSort,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SwapVert,
                        contentDescription = "정렬 변경",
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(sortOption.label, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (onlyUngeocoded) {
                Text(
                    text = "지도 미표시 매장",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(end = 8.dp),
                )
            } else if (showViewOnMap) {
                TextButton(
                    onClick = onViewResultsOnMap,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Map,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("지도 보기", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun SearchLocationPromptBanner(
    isLocating: Boolean,
    onRequestLocation: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.MyLocation,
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
                onClick = onRequestLocation,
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
