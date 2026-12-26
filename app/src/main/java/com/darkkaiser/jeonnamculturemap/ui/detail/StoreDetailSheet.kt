package com.darkkaiser.jeonnamculturemap.ui.detail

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.DirectionsTransit
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode
import com.darkkaiser.jeonnamculturemap.domain.util.DistanceCalculator
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StoreDetailSheet(
    store: Store,
    note: String,
    activeCardIssuer: CardIssuerFilter,
    externalMapPreference: ExternalMapPreference,
    travelMode: TravelMode,
    onTravelModeChange: (TravelMode) -> Unit,
    onToggleBookmark: (((Boolean) -> Unit) -> Unit),
    onSaveNote: (String) -> Unit,
    onViewOnMap: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var noteDraft by rememberSaveable(store.id) { mutableStateOf(note) }
    var lastObservedNote by rememberSaveable(store.id) { mutableStateOf(note) }
    var pendingCloseAction by rememberSaveable(store.id) { mutableStateOf<PendingSheetCloseAction?>(null) }

    LaunchedEffect(store.id, note) {
        if (note != lastObservedNote) {
            if (noteDraft.trim() == lastObservedNote.trim()) {
                noteDraft = note
            }
            lastObservedNote = note
        }
    }

    val hasUnsavedNote = noteDraft.trim() != note.trim()
    val currentHasUnsavedNote by rememberUpdatedState(hasUnsavedNote)
    val isCardMismatch = when (activeCardIssuer) {
        CardIssuerFilter.GWANGJU_BANK -> !store.supportGwangju
        CardIssuerFilter.NH_CARD -> !store.supportNh
        CardIssuerFilter.ALL -> false
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            if (targetValue == SheetValue.Hidden && currentHasUnsavedNote) {
                pendingCloseAction = PendingSheetCloseAction.DISMISS
                false
            } else {
                true
            }
        },
    )

    fun showFeedback(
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

    ModalBottomSheet(
        onDismissRequest = {
            if (hasUnsavedNote) {
                pendingCloseAction = PendingSheetCloseAction.DISMISS
            } else {
                onDismiss()
            }
        },
        sheetState = sheetState,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = store.name,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        if (store.rawCategory.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "카드사 등록 업종: ${store.rawCategory}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            onToggleBookmark { nowBookmarked ->
                                if (nowBookmarked) {
                                    showFeedback("즐겨찾기에 추가했습니다.")
                                } else {
                                    showFeedback(
                                        message = "즐겨찾기에서 해제했습니다.",
                                        actionLabel = "실행 취소",
                                        onAction = { onToggleBookmark {} },
                                    )
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (store.isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = if (store.isBookmarked) "즐겨찾기 해제" else "즐겨찾기 추가",
                            tint = if (store.isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = {
                            ExternalMapIntents.shareStore(
                                context = context,
                                store = store,
                                onError = { showFeedback(it) },
                            )
                        },
                    ) {
                        Icon(imageVector = Icons.Outlined.Share, contentDescription = "공유")
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CategoryBadge(category = store.category)
                    CardSupportBadge(store = store)
                    val distText = DistanceCalculator.formatDistance(store.distanceMeters)
                    if (distText.isNotEmpty()) {
                        Text(
                            text = "내 위치에서 $distText",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }

                if (isCardMismatch) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "설정된 ${activeCardIssuer.shortLabel}로는 결제가 제한될 수 있는 가맹점입니다.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = store.address.ifBlank { store.sigungu },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (store.address.isNotBlank()) {
                        IconButton(
                            onClick = {
                                ExternalMapIntents.copyAddress(
                                    context = context,
                                    address = store.address,
                                    onCopiedFeedback = { showFeedback(it) },
                                )
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "주소 복사",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                if (!store.phone.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.Phone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = store.phone,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                ExternalMapIntents.dialPhone(
                                    context = context,
                                    phone = store.phone,
                                    onError = { showFeedback(it) },
                                )
                            },
                        ) {
                            Text("전화 걸기")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                if (store.hasLocation) {
                    // 이동 수단 선택 (도보 / 대중교통 / 자동차)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TravelMode.entries.forEach { mode ->
                            val modeIcon = when (mode) {
                                TravelMode.CAR -> Icons.Outlined.DirectionsCar
                                TravelMode.PUBLIC_TRANSIT -> Icons.Outlined.DirectionsTransit
                                TravelMode.WALK -> Icons.AutoMirrored.Outlined.DirectionsWalk
                            }
                            FilterChip(
                                selected = travelMode == mode,
                                onClick = { onTravelModeChange(mode) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = modeIcon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(mode.label) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (externalMapPreference) {
                            ExternalMapPreference.KAKAO -> {
                                Button(
                                    onClick = {
                                        ExternalMapIntents.openKakaoDirections(
                                            context = context,
                                            store = store,
                                            travelMode = travelMode,
                                            onError = { showFeedback(it) },
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("카카오맵 길찾기", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        ExternalMapIntents.openNaverDirections(
                                            context = context,
                                            store = store,
                                            travelMode = travelMode,
                                            onError = { showFeedback(it) },
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text("네이버", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            ExternalMapPreference.NAVER -> {
                                Button(
                                    onClick = {
                                        ExternalMapIntents.openNaverDirections(
                                            context = context,
                                            store = store,
                                            travelMode = travelMode,
                                            onError = { showFeedback(it) },
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("네이버 길찾기", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        ExternalMapIntents.openKakaoDirections(
                                            context = context,
                                            store = store,
                                            travelMode = travelMode,
                                            onError = { showFeedback(it) },
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text("카카오맵", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            ExternalMapPreference.BOTH -> {
                                Button(
                                    onClick = {
                                        ExternalMapIntents.openKakaoDirections(
                                            context = context,
                                            store = store,
                                            travelMode = travelMode,
                                            onError = { showFeedback(it) },
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.Directions, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("카카오맵", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        ExternalMapIntents.openNaverDirections(
                                            context = context,
                                            store = store,
                                            travelMode = travelMode,
                                            onError = { showFeedback(it) },
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.Directions, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("네이버 지도", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    if (onViewOnMap != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                if (hasUnsavedNote) {
                                    pendingCloseAction = PendingSheetCloseAction.VIEW_ON_MAP
                                } else {
                                    onViewOnMap()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Outlined.Map, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("지도에서 위치 보기")
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocationOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "주소 좌표가 확인되지 않아 지도에 핀이 표시되지 않는 매장입니다. 외부 지도에서 이름으로 검색해 보세요.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                ExternalMapIntents.openKakaoPlaceSearch(
                                    context = context,
                                    store = store,
                                    onError = { showFeedback(it) },
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("카카오맵 검색", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                ExternalMapIntents.openNaverPlaceSearch(
                                    context = context,
                                    store = store,
                                    onError = { showFeedback(it) },
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("네이버 검색", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "나만의 매장 메모",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (note.isNotBlank()) {
                        TextButton(
                            onClick = {
                                val previousNote = note
                                noteDraft = ""
                                onSaveNote("")
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                showFeedback(
                                    message = "메모가 삭제되었습니다.",
                                    actionLabel = "실행 취소",
                                    onAction = {
                                        noteDraft = previousNote
                                        onSaveNote(previousNote)
                                    },
                                )
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("삭제")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = { Text("예: 영화관 현장 발권만 가능, 주차 2시간 무료") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val isClearingSavedNote = noteDraft.isBlank() && note.isNotBlank()
                    Button(
                        onClick = {
                            val previousNote = note
                            onSaveNote(noteDraft)
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            if (isClearingSavedNote) {
                                showFeedback(
                                    message = "메모가 삭제되었습니다.",
                                    actionLabel = "실행 취소",
                                    onAction = {
                                        noteDraft = previousNote
                                        onSaveNote(previousNote)
                                    },
                                )
                            } else {
                                showFeedback("메모가 저장되었습니다.")
                            }
                        },
                        enabled = hasUnsavedNote,
                    ) {
                        Text(if (isClearingSavedNote) "메모 삭제" else "메모 저장")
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

    pendingCloseAction?.let { action ->
        val isMovingToMap = action == PendingSheetCloseAction.VIEW_ON_MAP && onViewOnMap != null
        val finishAction: () -> Unit = {
            pendingCloseAction = null
            if (isMovingToMap) {
                onViewOnMap?.invoke()
            } else {
                onDismiss()
            }
        }
        AlertDialog(
            onDismissRequest = { pendingCloseAction = null },
            title = { Text("작성 중인 메모가 있습니다") },
            text = {
                Text(
                    if (isMovingToMap) {
                        "변경한 매장 메모를 저장하지 않고 지도로 이동하시겠습니까?"
                    } else {
                        "변경한 매장 메모를 저장하지 않고 닫으시겠습니까?"
                    },
                )
            },
            confirmButton = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = finishAction,
                    ) {
                        Text(
                            text = "저장 안 함",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    TextButton(
                        onClick = {
                            onSaveNote(noteDraft)
                            finishAction()
                        },
                    ) {
                        Text(if (isMovingToMap) "저장 후 이동" else "저장 후 닫기")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCloseAction = null }) {
                    Text("계속 작성")
                }
            },
        )
    }
}

private enum class PendingSheetCloseAction {
    DISMISS,
    VIEW_ON_MAP,
}
