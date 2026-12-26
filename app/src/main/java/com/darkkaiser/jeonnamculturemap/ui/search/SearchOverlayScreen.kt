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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.ui.common.StoreRowItem

@Composable
fun SearchOverlayScreen(
    query: String,
    cardIssuer: CardIssuerFilter,
    selectedSigungu: String?,
    selectedCategories: Set<StoreCategory>,
    onlyUngeocoded: Boolean,
    ungeocodedCount: Int,
    recentSearches: List<String>,
    results: List<Store>,
    storeNotes: Map<String, String>,
    onQueryChange: (String) -> Unit,
    onCommitSearch: (String) -> Unit,
    onCardIssuerChange: (CardIssuerFilter) -> Unit,
    onClearSigungu: () -> Unit,
    onToggleCategory: (StoreCategory) -> Unit,
    onToggleOnlyUngeocoded: () -> Unit,
    onResetFilters: () -> Unit,
    onSelectRecent: (String) -> Unit,
    onDeleteRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onSelectStore: (Store) -> Unit,
    onToggleBookmark: (String) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val hasActiveExtraFilters =
        selectedSigungu != null || selectedCategories.isNotEmpty() || onlyUngeocoded
    val hasAnyFilterOrQuery =
        query.isNotBlank() || cardIssuer != CardIssuerFilter.ALL || hasActiveExtraFilters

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

            // 1줄: 카드사 필터 + 위치 미확인 사용처 모아보기 필터
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CardIssuerFilter.entries.forEach { issuer ->
                    FilterChip(
                        selected = cardIssuer == issuer,
                        onClick = { onCardIssuerChange(issuer) },
                        label = { Text(issuer.shortLabel) },
                    )
                }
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

            // 2줄: 지도에서 유지 중인 시·군 / 업종 필터 노출 및 원탭 해제
            if (hasActiveExtraFilters) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "적용 필터",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (selectedSigungu != null) {
                        InputChip(
                            selected = true,
                            onClick = onClearSigungu,
                            label = { Text(selectedSigungu) },
                            trailingIcon = {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "$selectedSigungu 필터 해제",
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                    selectedCategories.forEach { category ->
                        InputChip(
                            selected = true,
                            onClick = { onToggleCategory(category) },
                            label = { Text(category.shortLabel) },
                            trailingIcon = {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "${category.shortLabel} 필터 해제",
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                    if (onlyUngeocoded) {
                        InputChip(
                            selected = true,
                            onClick = onToggleOnlyUngeocoded,
                            label = { Text("위치 미확인만") },
                            trailingIcon = {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "위치 미확인 필터 해제",
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                    TextButton(onClick = onResetFilters) {
                        Text("전체 해제")
                    }
                }
            }

            val showRecentSection = query.isBlank() && recentSearches.isNotEmpty()

            // 결과 요약 헤더
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val countLabel = if (results.size >= 200) {
                    "검색 결과 상위 200곳 표시"
                } else {
                    "검색 결과 ${results.size}곳"
                }
                Text(
                    text = countLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
                if (onlyUngeocoded) {
                    Text(
                        text = "지도 미표시 매장",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            HorizontalDivider()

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
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 16.dp),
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
                                onToggleBookmark = { onToggleBookmark(store.id) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
