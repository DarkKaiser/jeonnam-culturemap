package com.darkkaiser.jeonnamculturemap.ui.menu

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.ui.common.StoreRowItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksSheet(
    stores: List<Store>,
    storeNotes: Map<String, String>,
    onSelectStore: (Store) -> Unit,
    onToggleBookmark: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = "즐겨찾기 사용처 (${stores.size}곳)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            HorizontalDivider()
            if (stores.isEmpty()) {
                Text(
                    text = "즐겨찾기한 사용처가 아직 없습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 460.dp)) {
                    items(stores, key = { it.id }) { store ->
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
}
