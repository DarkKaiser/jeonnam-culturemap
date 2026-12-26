package com.darkkaiser.jeonnamculturemap.ui.guide

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darkkaiser.jeonnamculturemap.data.sync.SyncMetadata
import com.darkkaiser.jeonnamculturemap.data.sync.SyncProgress
import com.darkkaiser.jeonnamculturemap.domain.model.DatasetStats
import com.darkkaiser.jeonnamculturemap.domain.model.PolicyInfo
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.domain.util.CultureCardDeadlineCalculator
import com.darkkaiser.jeonnamculturemap.ui.detail.ExternalMapIntents
import com.darkkaiser.jeonnamculturemap.ui.detail.icon
import com.darkkaiser.jeonnamculturemap.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CultureCardGuideSheet(
    policyInfo: PolicyInfo,
    datasetStats: DatasetStats,
    syncMetadata: SyncMetadata,
    isSyncing: Boolean,
    syncProgressFlow: StateFlow<SyncProgress>,
    syncStatusMessage: String?,
    isSyncStatusError: Boolean,
    onRequestSync: () -> Unit,
    onSelectCategory: (StoreCategory) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val syncProgress by syncProgressFlow.collectAsStateWithLifecycle()
    val deadlineInfo = remember(policyInfo.deadlineDate) {
        CultureCardDeadlineCalculator.calculate(policyInfo.deadlineDate)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "전남청년 문화복지카드 안내",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "전남 도내 청년의 문화생활·자기계발을 지원하는 ${policyInfo.annualAmountText} 복지비 사용처를 지도에서 확인하세요.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(14.dp))

            // 연간 사용 마감 D-Day 카드
            val deadlineBg = if (deadlineInfo.isUrgent) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
            }
            val deadlineFg = if (deadlineInfo.isUrgent) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            }
            val deadlineBadgeBg = if (deadlineInfo.isUrgent) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            }
            val deadlineBadgeFg = if (deadlineInfo.isUrgent) {
                MaterialTheme.colorScheme.onError
            } else {
                MaterialTheme.colorScheme.onPrimary
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = deadlineBg,
                border = BorderStroke(1.dp, deadlineBadgeBg.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = deadlineBadgeBg,
                    ) {
                        Text(
                            text = deadlineInfo.badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            color = deadlineBadgeFg,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.EventAvailable,
                                contentDescription = null,
                                tint = deadlineFg,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = deadlineInfo.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = deadlineFg,
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = deadlineInfo.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = deadlineFg.copy(alpha = 0.88f),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 발급 카드사 및 신청 안내 카드
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                ),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.CreditCard,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "신청 방법 및 시·군별 발급 카드사",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "• 지원 금액: ${policyInfo.annualAmountText} (${policyInfo.programYear}년 기준)\n" +
                            "• 신청 기간: ${policyInfo.applicationPeriodText}\n" +
                            "• 시 지역(목포·여수·순천·나주·광양): 광주은행 체크카드\n" +
                            "• 군 지역(담양~신안 17개 군): NH농협카드\n" +
                            "• 오프라인: 주소지 관할 읍·면·동 행정복지센터 방문 접수",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { ExternalMapIntents.openWebUrl(context, policyInfo.gov24Url) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("정부24 신청·자격 안내 바로가기")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { ExternalMapIntents.openWebUrl(context, policyInfo.gwangjuBankUrl) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("광주은행(시)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { ExternalMapIntents.openWebUrl(context, policyInfo.nhCardUrl) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("농협카드(군)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { ExternalMapIntents.dialPhone(context, policyInfo.gwangjuBankPhone) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Phone, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("광주은행 문의", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { ExternalMapIntents.dialPhone(context, policyInfo.nhCardPhone) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Phone, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("농협카드 문의", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 결제 주의사항 카드
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                ),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "결제 전 꼭 확인하세요",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "• 전라남도 22개 시·군 도내 오프라인 가맹점에서만 사용할 수 있습니다. (광주광역시·타 시·도·온라인 결제 불가)\n" +
                            "• 일반 음식점·카페·편의점·미용실·의류·병원은 제외되며, 카드사 등록 대표 업종 기준으로 승인됩니다.\n" +
                            "• 키오스크나 PG사(결제대행사) 단말기 이용 매장은 타 지역 결제로 인식되어 승인 거절될 수 있습니다.\n" +
                            "• 복지비 잔액보다 큰 금액을 결제하면 잔액 차감 후 부족분은 체크카드 연결 계좌에서 복합 출금됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "8개 대표 사용 업종 바로 찾기",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            val isDark = LocalIsDarkTheme.current
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                StoreCategory.entries.forEach { category ->
                    val catColor = Color(if (isDark) category.darkColorArgb else category.colorArgb)
                    AssistChip(
                        onClick = { onSelectCategory(category) },
                        label = { Text(category.displayName, style = MaterialTheme.typography.labelMedium) },
                        leadingIcon = {
                            Icon(
                                imageVector = category.icon,
                                contentDescription = null,
                                tint = catColor,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "데이터 동기화 현황",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            val syncedTimeText = remember(syncMetadata.lastSyncedAtMillis) {
                if (syncMetadata.lastSyncedAtMillis > 0L) {
                    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA)
                        .format(Date(syncMetadata.lastSyncedAtMillis))
                } else {
                    "기록 없음"
                }
            }
            Text(
                text = "총 ${datasetStats.totalCount}곳 (지도 표시 ${datasetStats.geocodedCount}곳 · 위치 미확인 ${datasetStats.ungeocodedCount}곳)\n" +
                    "버전: ${syncMetadata.version.ifBlank { "내장 시드" }} (${syncMetadata.dataSource})\n" +
                    "마지막 확인: $syncedTimeText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isSyncing) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = syncProgress.message,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (syncProgress.isIndeterminate) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                        strokeCap = StrokeCap.Round,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { syncProgress.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                        strokeCap = StrokeCap.Round,
                    )
                }
            } else if (!syncStatusMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                val containerColor = if (isSyncStatusError) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                }
                val contentColor = if (isSyncStatusError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = containerColor,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (isSyncStatusError) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = syncStatusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = onRequestSync,
                enabled = !isSyncing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("최신 데이터 확인 중...")
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("최신 사용처 데이터 동기화")
                }
            }
        }
    }
}
