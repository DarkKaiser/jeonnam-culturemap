package com.darkkaiser.jeonnamculturemap.ui.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.BuildConfig
import com.darkkaiser.jeonnamculturemap.domain.model.AppThemeMode
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DrawerSyncTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM.dd HH:mm", Locale.KOREA)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppMenuDrawer(
    bookmarkCount: Int,
    cardIssuer: CardIssuerFilter,
    themeMode: AppThemeMode,
    externalMapPref: ExternalMapPreference,
    syncVersion: String,
    lastSyncedAtMillis: Long,
    totalStoreCount: Int,
    isSyncing: Boolean,
    onSelectCardIssuer: (CardIssuerFilter) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    onSelectExternalMap: (ExternalMapPreference) -> Unit,
    onOpenGuide: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onRequestSync: () -> Unit,
) {
    ModalDrawerSheet {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            Text(
                text = "전남청년 문화복지맵",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "v${BuildConfig.VERSION_NAME} · 전남 22개 시·군 사용처 안내",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            NavigationDrawerItem(
                label = { Text("문화복지카드 이용·신청 안내 (정부24)") },
                selected = false,
                onClick = onOpenGuide,
                icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
            )
            NavigationDrawerItem(
                label = { Text("즐겨찾기 ($bookmarkCount)") },
                selected = false,
                onClick = onOpenBookmarks,
                icon = { Icon(Icons.Outlined.BookmarkBorder, contentDescription = null) },
            )
            val syncSubtitle = remember(isSyncing, syncVersion, totalStoreCount, lastSyncedAtMillis) {
                if (isSyncing) {
                    "최신 사용처 데이터 확인 중..."
                } else {
                    val versionLabel = syncVersion.ifBlank { "내장 시드" }
                    val timeLabel = if (lastSyncedAtMillis > 0L) {
                        Instant.ofEpochMilli(lastSyncedAtMillis)
                            .atZone(ZoneId.systemDefault())
                            .format(DrawerSyncTimeFormatter)
                    } else {
                        "미확인"
                    }
                    "$versionLabel · ${totalStoreCount}곳 · $timeLabel"
                }
            }
            NavigationDrawerItem(
                label = {
                    Column {
                        Text("사용처 데이터 동기화", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = syncSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                selected = false,
                onClick = { if (!isSyncing) onRequestSync() },
                icon = {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                    }
                },
            )

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Text("내 발급 카드사 기본 필터", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CardIssuerFilter.entries.forEach { issuer ->
                    FilterChip(
                        selected = cardIssuer == issuer,
                        onClick = { onSelectCardIssuer(issuer) },
                        label = { Text(issuer.shortLabel) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("화면 테마", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                AppThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = { onSelectTheme(mode) },
                        label = { Text(mode.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("길찾기 기본 지도 앱", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ExternalMapPreference.entries.forEach { pref ->
                    FilterChip(
                        selected = externalMapPref == pref,
                        onClick = { onSelectExternalMap(pref) },
                        label = { Text(pref.label) },
                    )
                }
            }
        }
    }
}
