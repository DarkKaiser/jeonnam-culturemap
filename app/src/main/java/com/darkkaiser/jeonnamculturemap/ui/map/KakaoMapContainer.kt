package com.darkkaiser.jeonnamculturemap.ui.map

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darkkaiser.jeonnamculturemap.BuildConfig
import com.darkkaiser.jeonnamculturemap.domain.model.GeoBounds
import com.darkkaiser.jeonnamculturemap.domain.model.JeonnamSigungu
import com.darkkaiser.jeonnamculturemap.domain.model.LatLngPoint
import com.darkkaiser.jeonnamculturemap.domain.model.MapDisplayMode
import com.darkkaiser.jeonnamculturemap.domain.model.MapVisualStyle
import com.darkkaiser.jeonnamculturemap.domain.model.SameLocationGroup
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.util.ClusterItem
import com.darkkaiser.jeonnamculturemap.ui.main.CameraMoveCommand
import com.darkkaiser.jeonnamculturemap.ui.main.CameraPositionState
import com.darkkaiser.jeonnamculturemap.ui.main.ZoomStepCommand
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.KakaoMapReadyCallback
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.MapGravity
import com.kakao.vectormap.MapLifeCycleCallback
import com.kakao.vectormap.MapType
import com.kakao.vectormap.MapView
import com.kakao.vectormap.MapViewInfo
import com.kakao.vectormap.camera.CameraAnimation
import com.kakao.vectormap.camera.CameraUpdateFactory
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
fun KakaoMapContainer(
    displayMode: MapDisplayMode,
    mapVisualStyle: MapVisualStyle,
    sigunguCounts: List<SigunguAggregate>,
    storesInBounds: List<Store>,
    coordinateGroups: List<SameLocationGroup>,
    clusterItems: List<ClusterItem>? = null,
    selectedStore: Store?,
    userLocation: LatLngPoint?,
    initialCameraPosition: CameraPositionState? = null,
    pendingCameraCommand: CameraMoveCommand?,
    onCameraCommandConsumed: (Long) -> Unit,
    pendingZoomCommand: ZoomStepCommand?,
    onZoomCommandConsumed: (Long) -> Unit,
    onCameraIdle: (GeoBounds, Double, LatLngPoint) -> Unit,
    onSigunguBadgeClick: (SigunguAggregate) -> Unit,
    onStorePinClick: (Store) -> Unit,
    onBuildingGroupClick: (SameLocationGroup) -> Unit,
    onMapClick: () -> Unit = {},
    onOpenSearch: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (BuildConfig.KAKAO_NATIVE_APP_KEY.isBlank()) {
        MissingMapKeyPlaceholder(onOpenSearch = onOpenSearch, modifier = modifier)
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val localDensity = LocalDensity.current
    val density = localDensity.density
    val navBarBottomPx = WindowInsets.navigationBars.getBottom(localDensity)

    val currentOnCameraIdle by rememberUpdatedState(onCameraIdle)
    val currentOnSigunguClick by rememberUpdatedState(onSigunguBadgeClick)
    val currentOnStoreClick by rememberUpdatedState(onStorePinClick)
    val currentOnBuildingClick by rememberUpdatedState(onBuildingGroupClick)
    val currentOnMapClick by rememberUpdatedState(onMapClick)
    val currentUserLocation by rememberUpdatedState(userLocation)
    val currentInitialCamera by rememberUpdatedState(initialCameraPosition)
    val currentMapVisualStyle by rememberUpdatedState(mapVisualStyle)
    val currentNavBarBottomPx by rememberUpdatedState(navBarBottomPx)

    var retryNonce by remember { mutableIntStateOf(0) }
    val currentRetryNonce by rememberUpdatedState(retryNonce)
    var kakaoMapRef by remember { mutableStateOf<KakaoMap?>(null) }
    var currentZoom by remember { mutableDoubleStateOf(JeonnamSigungu.DEFAULT_ZOOM) }
    var mapErrorMessage by remember { mutableStateOf<String?>(null) }

    val overlayController = remember(context) {
        MapOverlayController(
            context = context,
            onSigunguClicked = { currentOnSigunguClick(it) },
            onStoreClicked = { currentOnStoreClick(it) },
            onBuildingGroupClicked = { currentOnBuildingClick(it) },
        )
    }

    val mapView = remember(retryNonce) { MapView(context) }
    val mainHandler = remember(retryNonce) { Handler(Looper.getMainLooper()) }
    val mapLifecycle = remember(retryNonce) { MapLifecycleGate() }

    DisposableEffect(lifecycleOwner, mapView) {
        val boundNonce = retryNonce
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapLifecycle.resumeIfNeeded { mapView.resume() }
                Lifecycle.Event.ON_PAUSE -> mapLifecycle.pauseIfNeeded { mapView.pause() }
                Lifecycle.Event.ON_DESTROY -> if (boundNonce == currentRetryNonce) overlayController.clear()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mainHandler.removeCallbacksAndMessages(null)
            if (boundNonce == currentRetryNonce) overlayController.clear()
            mapLifecycle.finishIfStarted(
                onPause = { mapView.pause() },
                onFinish = { mapView.finish() },
            )
        }
    }

    val isSkyview = mapVisualStyle == MapVisualStyle.SKYVIEW

    LaunchedEffect(kakaoMapRef, displayMode, currentZoom, sigunguCounts, storesInBounds, coordinateGroups, clusterItems, isSkyview) {
        val map = kakaoMapRef ?: return@LaunchedEffect
        overlayController.render(
            kakaoMap = map,
            displayMode = displayMode,
            zoom = currentZoom,
            sigunguCounts = sigunguCounts,
            storesInBounds = storesInBounds,
            coordinateGroups = coordinateGroups,
            clusterItems = clusterItems,
            isSkyview = isSkyview,
        )
    }

    LaunchedEffect(kakaoMapRef, userLocation) {
        kakaoMapRef?.let { overlayController.renderUserLocation(it, userLocation) }
    }

    LaunchedEffect(kakaoMapRef, selectedStore, isSkyview) {
        kakaoMapRef?.let { overlayController.renderSelectedStore(it, selectedStore, isSkyview) }
    }

    LaunchedEffect(kakaoMapRef, mapVisualStyle) {
        kakaoMapRef?.let { applyMapVisualStyle(it, mapVisualStyle) }
    }

    LaunchedEffect(kakaoMapRef, navBarBottomPx) {
        kakaoMapRef?.let { map ->
            runCatching {
                map.logo?.setPosition(
                    MapGravity.BOTTOM or MapGravity.LEFT,
                    12f * density,
                    navBarBottomPx + 10f * density,
                )
            }
        }
    }

    LaunchedEffect(kakaoMapRef, pendingCameraCommand) {
        val map = kakaoMapRef ?: return@LaunchedEffect
        val cmd = pendingCameraCommand ?: return@LaunchedEffect
        map.moveCamera(
            CameraUpdateFactory.newCenterPosition(
                LatLng.from(cmd.latitude, cmd.longitude),
                cmd.zoom.roundToInt().coerceIn(7, 19),
            ),
            CameraAnimation.from(400),
        )
        onCameraCommandConsumed(cmd.id)
    }

    LaunchedEffect(kakaoMapRef, pendingZoomCommand) {
        val map = kakaoMapRef ?: return@LaunchedEffect
        val cmd = pendingZoomCommand ?: return@LaunchedEffect
        map.moveCamera(
            CameraUpdateFactory.zoomTo((map.zoomLevel + cmd.delta).coerceIn(7, 19)),
            CameraAnimation.from(250),
        )
        onZoomCommandConsumed(cmd.id)
    }

    Box(modifier = modifier.fillMaxSize()) {
        key(retryNonce) {
            val boundNonce = retryNonce
            AndroidView(
                factory = {
                    mapView.apply {
                        start(
                            object : MapLifeCycleCallback() {
                                override fun onMapDestroy() {
                                    mainHandler.post {
                                        if (boundNonce == currentRetryNonce) {
                                            mapLifecycle.markDestroyed()
                                            overlayController.clear()
                                            kakaoMapRef = null
                                        }
                                    }
                                }

                                override fun onMapError(error: Exception?) {
                                    Log.e("KakaoMapContainer", "카카오맵 초기화 오류", error)
                                    mainHandler.post {
                                        if (boundNonce == currentRetryNonce) {
                                            mapErrorMessage = error?.message ?: "지도 로드 오류"
                                        }
                                    }
                                }
                            },
                            object : KakaoMapReadyCallback() {
                                override fun getPosition(): LatLng {
                                    val saved = currentInitialCamera
                                    val loc = currentUserLocation
                                    return when {
                                        saved != null -> LatLng.from(saved.latitude, saved.longitude)
                                        loc != null -> LatLng.from(loc.latitude, loc.longitude)
                                        else -> LatLng.from(JeonnamSigungu.DEFAULT_LAT, JeonnamSigungu.DEFAULT_LNG)
                                    }
                                }

                                override fun getZoomLevel(): Int {
                                    val saved = currentInitialCamera
                                    return when {
                                        saved != null -> saved.zoom.roundToInt().coerceIn(7, 19)
                                        currentUserLocation != null -> 15
                                        else -> JeonnamSigungu.DEFAULT_ZOOM.roundToInt()
                                    }
                                }

                                override fun onMapReady(kakaoMap: KakaoMap) {
                                    if (boundNonce != currentRetryNonce) return
                                    mapErrorMessage = null
                                    kakaoMapRef = kakaoMap
                                    runCatching {
                                        kakaoMap.logo?.setPosition(
                                            MapGravity.BOTTOM or MapGravity.LEFT,
                                            12f * density,
                                            currentNavBarBottomPx + 10f * density,
                                        )
                                    }
                                    overlayController.attachClickListener(kakaoMap)
                                    kakaoMap.setOnMapClickListener { _, _, _, _ -> currentOnMapClick() }
                                    applyMapVisualStyle(kakaoMap, currentMapVisualStyle)
                                    kakaoMap.setOnCameraMoveEndListener { map, pos, _ ->
                                        val zoom = pos.zoomLevel.toDouble()
                                        currentZoom = zoom
                                        currentOnCameraIdle(
                                            extractViewportBounds(map, pos.position.latitude, pos.position.longitude, zoom),
                                            zoom,
                                            LatLngPoint(pos.position.latitude, pos.position.longitude),
                                        )
                                    }
                                    val initZoom = kakaoMap.zoomLevel.toDouble()
                                    currentZoom = initZoom
                                    val initPos = kakaoMap.cameraPosition?.position
                                        ?: LatLng.from(JeonnamSigungu.DEFAULT_LAT, JeonnamSigungu.DEFAULT_LNG)
                                    currentOnCameraIdle(
                                        extractViewportBounds(kakaoMap, initPos.latitude, initPos.longitude, initZoom),
                                        initZoom,
                                        LatLngPoint(initPos.latitude, initPos.longitude),
                                    )
                                }
                            },
                        )
                        mapLifecycle.markStarted()
                        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            mapLifecycle.resumeIfNeeded { resume() }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        mapErrorMessage?.let { msg ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f))
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Outlined.Map, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(32.dp))
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("지도를 불러오지 못했습니다", style = MaterialTheme.typography.titleSmall)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(msg, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(
                            onClick = {
                                mapErrorMessage = null
                                kakaoMapRef = null
                                overlayController.clear()
                                retryNonce++
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("다시 시도")
                        }
                        if (onOpenSearch != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = onOpenSearch,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("목록·검색으로 계속 보기")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun applyMapVisualStyle(kakaoMap: KakaoMap, style: MapVisualStyle) {
    val target = when (style) {
        MapVisualStyle.NORMAL -> MapType.NORMAL
        MapVisualStyle.SKYVIEW -> MapType.SKYVIEW
    }
    if (kakaoMap.mapViewInfo?.mapType != target.value) {
        kakaoMap.changeMapViewInfo(MapViewInfo.from("openmap", target))
    }
}

private fun extractViewportBounds(kakaoMap: KakaoMap, centerLat: Double, centerLng: Double, zoom: Double): GeoBounds {
    val vp = kakaoMap.viewport
    if (vp.width() > 0 && vp.height() > 0) {
        val corners = listOfNotNull(
            kakaoMap.fromScreenPoint(0, 0),
            kakaoMap.fromScreenPoint(vp.width(), 0),
            kakaoMap.fromScreenPoint(0, vp.height()),
            kakaoMap.fromScreenPoint(vp.width(), vp.height()),
        ).map { LatLngPoint(it.latitude, it.longitude) }
        if (corners.size == 4) {
            computeBoundsFromCorners(corners)?.let { return it }
        }
    }
    val half = 0.015 * 2.0.pow((14.0 - zoom).coerceIn(-4.0, 6.0))
    return GeoBounds(centerLat - half, centerLat + half, centerLng - half, centerLng + half)
}

internal class MapLifecycleGate {
    var started: Boolean = false
        private set
    var resumed: Boolean = false
        private set

    fun markStarted() {
        started = true
    }

    fun markDestroyed() {
        started = false
        resumed = false
    }

    fun resumeIfNeeded(onResume: () -> Unit) {
        if (!started || resumed) return
        if (runCatching(onResume).isSuccess) {
            resumed = true
        }
    }

    fun pauseIfNeeded(onPause: () -> Unit) {
        if (!started || !resumed) return
        runCatching(onPause)
        resumed = false
    }

    fun finishIfStarted(onPause: () -> Unit, onFinish: () -> Unit) {
        if (!started) return
        if (resumed) {
            runCatching(onPause)
            resumed = false
        }
        runCatching(onFinish)
        started = false
    }
}

internal fun computeBoundsFromCorners(corners: List<LatLngPoint>): GeoBounds? {
    if (corners.isEmpty()) return null
    return GeoBounds(
        minLat = corners.minOf { it.latitude },
        maxLat = corners.maxOf { it.latitude },
        minLng = corners.minOf { it.longitude },
        maxLng = corners.maxOf { it.longitude },
    )
}

@Composable
private fun MissingMapKeyPlaceholder(
    onOpenSearch: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Outlined.Map, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.height(10.dp))
                Text("카카오맵 키가 아직 설정되지 않았습니다", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "local.properties에 KAKAO_NATIVE_APP_KEY를 입력하면 지도가 표시됩니다.\n목록 및 상단 검색은 지금도 바로 사용할 수 있습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (onOpenSearch != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    FilledTonalButton(onClick = onOpenSearch) {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("사용처 검색 열기")
                    }
                }
            }
        }
    }
}
