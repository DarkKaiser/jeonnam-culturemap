package com.darkkaiser.jeonnamculturemap.ui.main

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkkaiser.jeonnamculturemap.data.sync.SyncProgress
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode
import com.darkkaiser.jeonnamculturemap.domain.util.DistanceCalculator
import com.darkkaiser.jeonnamculturemap.ui.detail.CardSupportBadge
import com.darkkaiser.jeonnamculturemap.ui.detail.CategoryBadge
import com.darkkaiser.jeonnamculturemap.ui.detail.ExternalMapIntents
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun SyncProgressIndicatorBar(
    syncProgressFlow: StateFlow<SyncProgress>,
) {
    val syncProgress by syncProgressFlow.collectAsStateWithLifecycle()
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

@Composable
internal fun ManualSyncStatusBanner(
    syncProgressFlow: StateFlow<SyncProgress>,
    modifier: Modifier = Modifier,
) {
    val syncProgress by syncProgressFlow.collectAsStateWithLifecycle()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.95f),
        shadowElevation = 2.dp,
        modifier = modifier.fillMaxWidth(),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyMapAreaBanner(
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
internal fun StorePreviewCard(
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
