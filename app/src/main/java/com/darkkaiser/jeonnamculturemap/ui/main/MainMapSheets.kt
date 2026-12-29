package com.darkkaiser.jeonnamculturemap.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.JeonnamSigungu
import com.darkkaiser.jeonnamculturemap.domain.model.SameLocationGroup
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.SortOption
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.ui.common.StoreRowItem
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoreListSheet(
    storesInBounds: List<Store>,
    totalCount: Int = storesInBounds.size,
    isLoading: Boolean = false,
    storeNotes: Map<String, String>,
    sortOption: SortOption,
    hasUserLocation: Boolean,
    isLocating: Boolean,
    hasActiveFilters: Boolean,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    onChangeSortOption: (SortOption) -> Unit,
    onRequestLocation: () -> Unit,
    onResetAllFilters: () -> Unit,
    onMoveToOverview: () -> Unit,
    onSelectStore: (Store) -> Unit,
    onToggleBookmark: (String, ((Boolean) -> Unit)?) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val showScrollToTop by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 3 }
    }
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                        text = "현재 지도 영역 사용처 (${if (isLoading && storesInBounds.isEmpty()) totalCount else storesInBounds.size}곳)",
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
                            onChangeSortOption(next)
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

                if (sortOption == SortOption.DISTANCE && !hasUserLocation && storesInBounds.isNotEmpty()) {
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

                HorizontalDivider()
                if (isLoading && storesInBounds.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "현재 지도 영역 사용처를 불러오는 중...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (storesInBounds.isEmpty()) {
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
                                FilledTonalButton(onClick = onResetAllFilters) {
                                    Text("필터 초기화")
                                }
                            }
                            OutlinedButton(onClick = onMoveToOverview) {
                                Text("전남 전체 보기")
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxWidth().heightIn(max = maxListHeight)) {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                            items(storesInBounds, key = { it.id }) { store ->
                                StoreRowItem(
                                    store = store,
                                    note = storeNotes[store.id],
                                    onClick = { onSelectStore(store) },
                                    onToggleBookmark = {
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
                                    },
                                )
                                HorizontalDivider()
                            }
                        }
                        if (showScrollToTop) {
                            SmallFloatingActionButton(
                                onClick = { scope.launch { listState.animateScrollToItem(0) } },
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
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SameLocationGroupSheet(
    group: SameLocationGroup,
    storeNotes: Map<String, String>,
    listState: LazyListState,
    onSelectStore: (Store) -> Unit,
    onToggleBookmark: (String, ((Boolean) -> Unit)?) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val buildingSnackbarHostState = remember { SnackbarHostState() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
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
                        text = "같은 건물 사용처 ${group.stores.size}곳",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    val groupAddress = group.stores
                        .firstNotNullOfOrNull { it.address.takeIf(String::isNotBlank) }
                        ?.let(::extractBuildingBaseAddress)
                        .orEmpty()
                        .ifBlank { group.primaryStore.sigungu }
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
                    state = listState,
                    modifier = Modifier.heightIn(max = 400.dp),
                ) {
                    items(group.stores, key = { it.id }) { store ->
                        StoreRowItem(
                            store = store,
                            note = storeNotes[store.id],
                            onClick = { onSelectStore(store) },
                            onToggleBookmark = {
                                onToggleBookmark(store.id) { nowBookmarked ->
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
                                                onToggleBookmark(store.id, null)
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SigunguPickerSheet(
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

private val ROAD_BASE_ADDRESS_REGEX =
    Regex("""^.*(?:로|길)(?:\s+\d+(?:-\d+)?(?=\s|$|,|\())?""")
private val JIBUN_BASE_ADDRESS_REGEX =
    Regex("""^.*(?:동|읍|면|리|가)(?:\s+산)?\s+\d+(?:-\d+)?(?=\s|$|,|\()""")
private val DETAIL_SUFFIX_REGEX =
    Regex("""(?:\s*,.*|\s*\(.*|\s+(?:지하\s*\d+층|\d+층|\d+동|제?\d+호|B\d+).*)$""")

internal fun extractBuildingBaseAddress(address: String): String {
    val trimmed = address.trim()
    if (trimmed.isBlank()) return ""
    ROAD_BASE_ADDRESS_REGEX.find(trimmed)?.value?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
    JIBUN_BASE_ADDRESS_REGEX.find(trimmed)?.value?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
    return trimmed.replace(DETAIL_SUFFIX_REGEX, "").trim().ifBlank { trimmed }
}
