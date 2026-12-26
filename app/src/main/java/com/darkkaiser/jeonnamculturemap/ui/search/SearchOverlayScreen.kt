package com.darkkaiser.jeonnamculturemap.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.ui.common.StoreRowItem

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchOverlayScreen(
    query: String,
    cardIssuer: CardIssuerFilter,
    recentSearches: List<String>,
    results: List<Store>,
    storeNotes: Map<String, String>,
    onQueryChange: (String) -> Unit,
    onCardIssuerChange: (CardIssuerFilter) -> Unit,
    onSelectRecent: (String) -> Unit,
    onDeleteRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onSelectStore: (Store) -> Unit,
    onToggleBookmark: (String) -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "닫기")
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("상호명, 주소, 업종 검색") },
                    singleLine = true,
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = "지우기")
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CardIssuerFilter.entries.forEach { issuer ->
                    FilterChip(
                        selected = cardIssuer == issuer,
                        onClick = { onCardIssuerChange(issuer) },
                        label = { Text(issuer.shortLabel) },
                    )
                }
            }

            if (query.isBlank() && recentSearches.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("최근 검색어", style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = onClearRecent) { Text("전체 삭제") }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    recentSearches.forEach { term ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.clickable { onSelectRecent(term) },
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(term, style = MaterialTheme.typography.bodySmall)
                                IconButton(onClick = { onDeleteRecent(term) }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "삭제")
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            HorizontalDivider()

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(results, key = { it.id }) { store ->
                    StoreRowItem(
                        store = store,
                        note = storeNotes[store.id],
                        onClick = { onSelectStore(store) },
                        onToggleBookmark = { onToggleBookmark(store.id) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}
