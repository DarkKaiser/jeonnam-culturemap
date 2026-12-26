package com.darkkaiser.jeonnamculturemap.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.LruCache
import com.darkkaiser.jeonnamculturemap.domain.model.LatLngPoint
import com.darkkaiser.jeonnamculturemap.domain.model.MapDisplayMode
import com.darkkaiser.jeonnamculturemap.domain.model.SameLocationGroup
import com.darkkaiser.jeonnamculturemap.domain.model.SigunguAggregate
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.domain.util.ClusterItem
import com.darkkaiser.jeonnamculturemap.domain.util.StoreClusterer
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.camera.CameraAnimation
import com.kakao.vectormap.camera.CameraUpdateFactory
import com.kakao.vectormap.label.CompetitionType
import com.kakao.vectormap.label.CompetitionUnit
import com.kakao.vectormap.label.LabelLayer
import com.kakao.vectormap.label.LabelLayerOptions
import com.kakao.vectormap.label.LabelManager
import com.kakao.vectormap.label.LabelOptions
import com.kakao.vectormap.label.LabelStyle
import com.kakao.vectormap.label.LabelStyles
import com.kakao.vectormap.label.LabelTextBuilder
import com.kakao.vectormap.label.LabelTextStyle
import com.kakao.vectormap.label.OrderingType
import kotlin.math.cos
import kotlin.math.sin

class MapOverlayController(
    private val context: Context,
    private val onSigunguClicked: (SigunguAggregate) -> Unit,
    private val onStoreClicked: (Store) -> Unit,
    private val onBuildingGroupClicked: (SameLocationGroup) -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private val effectiveFontScale: Float
        get() = context.resources.configuration.fontScale.coerceIn(1.0f, 1.35f)

    private val sigunguStyleCache = LruCache<String, LabelStyles>(64)
    private val clusterStyleCache = LruCache<Int, LabelStyles>(64)
    private val miniPinStyleCache = HashMap<String, LabelStyles>()
    private val pinStyleCache = HashMap<String, LabelStyles>()
    private val selectedPinStyleCache = HashMap<String, LabelStyles>()
    private val multiPinStyleCache = LruCache<String, LabelStyles>(64)
    private var userLocationStyle: LabelStyles? = null

    private var storesLayer: LabelLayer? = null
    private var userLocationLayer: LabelLayer? = null
    private var selectedStoreLayer: LabelLayer? = null
    private var lastRenderSignature: String = ""

    fun attachClickListener(kakaoMap: KakaoMap) {
        kakaoMap.setOnLabelClickListener { map, _, label ->
            when (val tag = label.tag) {
                is SigunguAggregate -> {
                    onSigunguClicked(tag)
                    true
                }
                is ClusterItem.Cluster -> {
                    val nextZoom = (map.zoomLevel + 2).coerceAtMost(18)
                    map.moveCamera(
                        CameraUpdateFactory.newCenterPosition(
                            LatLng.from(tag.latitude, tag.longitude),
                            nextZoom,
                        ),
                        CameraAnimation.from(350),
                    )
                    true
                }
                is Store -> {
                    onStoreClicked(tag)
                    true
                }
                is SameLocationGroup -> {
                    onBuildingGroupClicked(tag)
                    true
                }
                else -> false
            }
        }
    }

    fun render(
        kakaoMap: KakaoMap,
        displayMode: MapDisplayMode,
        zoom: Double,
        sigunguCounts: List<SigunguAggregate>,
        storesInBounds: List<Store>,
        coordinateGroups: List<SameLocationGroup>,
        clusterItems: List<ClusterItem>? = null,
        isSkyview: Boolean = false,
    ) {
        val signature = buildRenderSignature(
            displayMode = displayMode,
            zoom = zoom,
            sigunguCounts = sigunguCounts,
            storesInBounds = storesInBounds,
            coordinateGroups = coordinateGroups,
            clusterItems = clusterItems,
            isSkyview = isSkyview,
            fontScale = effectiveFontScale,
        )
        if (signature == lastRenderSignature) return
        lastRenderSignature = signature

        val layer = getOrCreateStoresLayer(kakaoMap) ?: return
        layer.removeAll()

        when (displayMode) {
            MapDisplayMode.SIGUNGU_BADGE -> renderSigunguBadges(kakaoMap, layer, sigunguCounts)
            MapDisplayMode.CLUSTER -> renderClusters(kakaoMap, layer, storesInBounds, zoom, clusterItems)
            MapDisplayMode.INDIVIDUAL_PIN -> renderIndividualAndBuildingPins(kakaoMap, layer, coordinateGroups, isSkyview)
        }
    }

    private fun getOrCreateStoresLayer(kakaoMap: KakaoMap): LabelLayer? {
        storesLayer?.let { return it }
        val lm = kakaoMap.labelManager ?: return null
        lm.getLayer(STORES_LAYER_ID)?.let { storesLayer = it; return it }
        val opts = LabelLayerOptions.from(STORES_LAYER_ID)
            .setCompetitionType(CompetitionType.Same)
            .setCompetitionUnit(CompetitionUnit.IconFirst)
            .setOrderingType(OrderingType.Rank)
            .setZOrder(LabelManager.DEFAULT_Z_ORDER)
        return lm.addLayer(opts)?.also { storesLayer = it }
    }

    fun renderUserLocation(kakaoMap: KakaoMap, userLocation: LatLngPoint?) {
        val lm = kakaoMap.labelManager ?: return
        val layer = userLocationLayer
            ?: lm.getLayer(USER_LOCATION_LAYER_ID)
            ?: lm.addLayer(
                LabelLayerOptions.from(USER_LOCATION_LAYER_ID)
                    .setCompetitionType(CompetitionType.None)
                    .setZOrder(LabelManager.DEFAULT_Z_ORDER + 2),
            )?.also { userLocationLayer = it }
            ?: return
        layer.removeAll()
        if (userLocation == null) return
        val styles = getOrCreateUserLocationStyle(kakaoMap) ?: return
        layer.addLabel(
            LabelOptions.from(LatLng.from(userLocation.latitude, userLocation.longitude))
                .setStyles(styles)
                .setRank(100),
        )
    }

    fun renderSelectedStore(kakaoMap: KakaoMap, selectedStore: Store?, isSkyview: Boolean = false) {
        val lm = kakaoMap.labelManager ?: return
        val layer = selectedStoreLayer
            ?: lm.getLayer(SELECTED_STORE_LAYER_ID)
            ?: lm.addLayer(
                LabelLayerOptions.from(SELECTED_STORE_LAYER_ID)
                    .setCompetitionType(CompetitionType.None)
                    .setZOrder(LabelManager.DEFAULT_Z_ORDER + 1),
            )?.also { selectedStoreLayer = it }
            ?: return
        layer.removeAll()
        val store = selectedStore ?: return
        val lat = store.latitude ?: return
        val lng = store.longitude ?: return
        val styles = getOrCreateSelectedPinStyle(kakaoMap, store.category, store.isBookmarked, isSkyview) ?: return
        layer.addLabel(
            LabelOptions.from(LatLng.from(lat, lng))
                .setStyles(styles)
                .setTexts(LabelTextBuilder().setTexts(store.name))
                .setTag(store)
                .setRank(90),
        )
    }

    fun clear() {
        sigunguStyleCache.evictAll()
        clusterStyleCache.evictAll()
        miniPinStyleCache.clear()
        pinStyleCache.clear()
        selectedPinStyleCache.clear()
        multiPinStyleCache.evictAll()
        userLocationStyle = null
        storesLayer = null
        userLocationLayer = null
        selectedStoreLayer = null
        lastRenderSignature = ""
    }

    private fun renderSigunguBadges(kakaoMap: KakaoMap, layer: LabelLayer, list: List<SigunguAggregate>) {
        for (agg in list) {
            val styles = getOrCreateSigunguBadgeStyle(kakaoMap, agg.sigungu, agg.count) ?: continue
            layer.addLabel(
                LabelOptions.from(LatLng.from(agg.centerLat, agg.centerLng))
                    .setStyles(styles)
                    .setTag(agg)
                    .setRank(20L + agg.count.coerceAtMost(1000)),
            )
        }
    }

    private fun renderClusters(
        kakaoMap: KakaoMap,
        layer: LabelLayer,
        stores: List<Store>,
        zoom: Double,
        precomputed: List<ClusterItem>?,
    ) {
        val items = precomputed ?: StoreClusterer.cluster(stores, zoom)
        for (item in items) {
            when (item) {
                is ClusterItem.Cluster -> {
                    val styles = getOrCreateClusterStyle(kakaoMap, item.count) ?: continue
                    layer.addLabel(
                        LabelOptions.from(LatLng.from(item.latitude, item.longitude))
                            .setStyles(styles)
                            .setTag(item)
                            .setRank(20L + item.count.coerceAtMost(500)),
                    )
                }
                is ClusterItem.Single -> {
                    val s = item.store
                    val lat = s.latitude ?: continue
                    val lng = s.longitude ?: continue
                    val styles = getOrCreateMiniCategoryPinStyle(kakaoMap, s.category, s.isBookmarked) ?: continue
                    layer.addLabel(
                        LabelOptions.from(LatLng.from(lat, lng))
                            .setStyles(styles)
                            .setTag(s)
                            .setRank(if (s.isBookmarked) 14L else 12L),
                    )
                }
            }
        }
    }

    private fun renderIndividualAndBuildingPins(
        kakaoMap: KakaoMap,
        layer: LabelLayer,
        groups: List<SameLocationGroup>,
        isSkyview: Boolean,
    ) {
        for (group in groups) {
            val pos = LatLng.from(group.latitude, group.longitude)
            if (group.isMultiStore) {
                val hasBookmarked = group.stores.any { it.isBookmarked }
                val styles = getOrCreateMultiStorePinStyle(kakaoMap, group.stores.size, hasBookmarked, isSkyview) ?: continue
                val shortPrimary = formatCaption(group.primaryStore.name, 8)
                layer.addLabel(
                    LabelOptions.from(pos)
                        .setStyles(styles)
                        .setTexts(LabelTextBuilder().setTexts("$shortPrimary 외 ${group.stores.size - 1}곳"))
                        .setTag(group)
                        .setRank(if (hasBookmarked) 30L else 25L + group.stores.size.coerceAtMost(10)),
                )
            } else {
                val store = group.primaryStore
                val styles = getOrCreateCategoryPinStyle(kakaoMap, store.category, store.isBookmarked, isSkyview) ?: continue
                layer.addLabel(
                    LabelOptions.from(pos)
                        .setStyles(styles)
                        .setTexts(LabelTextBuilder().setTexts(formatCaption(store.name, 12)))
                        .setTag(store)
                        .setRank(if (store.isBookmarked) 18L else 10L),
                )
            }
        }
    }

    private fun formatCaption(name: String, maxLen: Int): String {
        val t = name.trim()
        return if (t.length > maxLen) t.take(maxLen - 1) + "…" else t
    }

    private fun captionTextStyle(isSkyview: Boolean): LabelTextStyle {
        val textSizePx = (11.5f * density * effectiveFontScale).toInt().coerceAtLeast(18)
        val strokePx = (2.2f * density).toInt().coerceAtLeast(2)
        return if (isSkyview) {
            LabelTextStyle.from(textSizePx, Color.WHITE, strokePx, Color.parseColor("#0F172A"))
        } else {
            LabelTextStyle.from(textSizePx, Color.parseColor("#111827"), strokePx, Color.WHITE)
        }
    }

    private fun getOrCreateSigunguBadgeStyle(kakaoMap: KakaoMap, sigungu: String, count: Int): LabelStyles? {
        val key = "$sigungu:$count:${(effectiveFontScale * 10).toInt()}"
        sigunguStyleCache.get(key)?.let { return it }

        val label = "$sigungu $count"
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12.5f * density * effectiveFontScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val textW = textPaint.measureText(label)
        val width = (textW + 24f * density).toInt().coerceAtLeast((64 * density).toInt())
        val height = (textPaint.textSize + 14f * density).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val rect = RectF(1f, 1f, width - 1f, height - 1f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0284C7") }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }
        canvas.drawRoundRect(rect, height / 2f, height / 2f, bg)
        canvas.drawRoundRect(rect, height / 2f, height / 2f, stroke)
        val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, (width - textW) / 2f, baseline, textPaint)

        return kakaoMap.labelManager?.addLabelStyles(
            LabelStyles.from(LabelStyle.from(bitmap).setAnchorPoint(0.5f, 0.5f)),
        )?.also { sigunguStyleCache.put(key, it) }
    }

    private fun getOrCreateClusterStyle(kakaoMap: KakaoMap, size: Int): LabelStyles? {
        val key = size.coerceAtMost(1000)
        clusterStyleCache.get(key)?.let { return it }
        val dp = when {
            size >= 100 -> 48f
            size >= 20 -> 42f
            else -> 36f
        }
        val bgColor = when {
            size >= 100 -> Color.parseColor("#1E3A8A")
            size >= 20 -> Color.parseColor("#0284C7")
            else -> Color.parseColor("#0F766E")
        }
        val px = (dp * density).toInt()
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val c = px / 2f
        canvas.drawCircle(c, c, c - 2f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        canvas.drawCircle(
            c,
            c,
            c - 2f * density,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 2.5f * density
            },
        )
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 13f * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val label = if (size > 999) "999+" else size.toString()
        canvas.drawText(label, c, c - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
        return kakaoMap.labelManager?.addLabelStyles(
            LabelStyles.from(LabelStyle.from(bitmap).setAnchorPoint(0.5f, 0.5f)),
        )?.also { clusterStyleCache.put(key, it) }
    }

    private fun getOrCreateMiniCategoryPinStyle(
        kakaoMap: KakaoMap,
        category: StoreCategory,
        isBookmarked: Boolean,
    ): LabelStyles? {
        val key = "${category.code}:$isBookmarked"
        miniPinStyleCache[key]?.let { return it }
        val bitmap = drawPinBitmap(category, isBookmarked, 24f, 28f, 8.5f, false)
        return kakaoMap.labelManager?.addLabelStyles(
            LabelStyles.from(LabelStyle.from(bitmap).setAnchorPoint(0.5f, 1.0f)),
        )?.also { miniPinStyleCache[key] = it }
    }

    private fun getOrCreateCategoryPinStyle(
        kakaoMap: KakaoMap,
        category: StoreCategory,
        isBookmarked: Boolean,
        isSkyview: Boolean,
    ): LabelStyles? {
        val key = "${category.code}:$isBookmarked:$isSkyview:${(effectiveFontScale * 10).toInt()}"
        pinStyleCache[key]?.let { return it }
        val bitmap = drawPinBitmap(category, isBookmarked, 30f, 36f, 11.5f, false)
        val style = LabelStyle.from(bitmap)
            .setAnchorPoint(0.5f, 1.0f)
            .setPadding(2f * density)
            .setTextStyles(captionTextStyle(isSkyview))
        return kakaoMap.labelManager?.addLabelStyles(LabelStyles.from(style))
            ?.also { pinStyleCache[key] = it }
    }

    private fun getOrCreateSelectedPinStyle(
        kakaoMap: KakaoMap,
        category: StoreCategory,
        isBookmarked: Boolean,
        isSkyview: Boolean,
    ): LabelStyles? {
        val key = "${category.code}:$isBookmarked:$isSkyview:${(effectiveFontScale * 10).toInt()}"
        selectedPinStyleCache[key]?.let { return it }
        val bitmap = drawPinBitmap(category, isBookmarked, 50f, 54f, 15.5f, true)
        val style = LabelStyle.from(bitmap)
            .setAnchorPoint(0.5f, 1.0f)
            .setTextStyles(captionTextStyle(isSkyview))
        return kakaoMap.labelManager?.addLabelStyles(LabelStyles.from(style))
            ?.also { selectedPinStyleCache[key] = it }
    }

    private fun getOrCreateMultiStorePinStyle(
        kakaoMap: KakaoMap,
        count: Int,
        hasBookmarked: Boolean,
        isSkyview: Boolean,
    ): LabelStyles? {
        val key = "$count:$hasBookmarked:$isSkyview:${(effectiveFontScale * 10).toInt()}"
        multiPinStyleCache.get(key)?.let { return it }
        val label = "${count}곳"
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12f * density * effectiveFontScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val textW = tp.measureText(label)
        val w = (textW + 20f * density).toInt().coerceAtLeast((44f * density).toInt())
        val h = (tp.textSize + 14f * density).toInt().coerceAtLeast((28f * density).toInt())
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val rect = RectF(1.5f, 1.5f, w - 1.5f, h - 1.5f)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F766E") })
        canvas.drawRoundRect(
            rect,
            h / 2f,
            h / 2f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (hasBookmarked) BOOKMARK_GOLD else Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 2f * density
            },
        )
        canvas.drawText(label, (w - textW) / 2f, h / 2f - (tp.descent() + tp.ascent()) / 2f, tp)
        val style = LabelStyle.from(bitmap)
            .setAnchorPoint(0.5f, 0.5f)
            .setTextStyles(captionTextStyle(isSkyview))
        return kakaoMap.labelManager?.addLabelStyles(LabelStyles.from(style))
            ?.also { multiPinStyleCache.put(key, it) }
    }

    private fun getOrCreateUserLocationStyle(kakaoMap: KakaoMap): LabelStyles? {
        userLocationStyle?.let { return it }
        val px = (24f * density).toInt()
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val center = px / 2f
        c.drawCircle(center, center, center, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(64, 37, 99, 235) })
        c.drawCircle(center, center, 7.5f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        c.drawCircle(center, center, 5.5f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB") })
        return kakaoMap.labelManager?.addLabelStyles(
            LabelStyles.from(LabelStyle.from(bmp).setAnchorPoint(0.5f, 0.5f)),
        )?.also { userLocationStyle = it }
    }

    private fun drawPinBitmap(
        category: StoreCategory,
        isBookmarked: Boolean,
        widthDp: Float,
        heightDp: Float,
        radiusDp: Float,
        withHalo: Boolean,
    ): Bitmap {
        val w = (widthDp * density).toInt()
        val h = (heightDp * density).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = w / 2f
        val r = radiusDp * density
        val cy = r + (if (withHalo) 7.5f else 3f) * density
        val baseColor = category.colorArgb.toInt()

        if (withHalo) {
            canvas.drawCircle(
                cx,
                cy,
                r + 6f * density,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(80, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                },
            )
        }
        val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = baseColor }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isBookmarked) BOOKMARK_GOLD else Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = (if (withHalo) 2.8f else 2f) * density
        }
        val pointer = Path().apply {
            moveTo(cx - r * 0.55f, cy + r * 0.65f)
            lineTo(cx + r * 0.55f, cy + r * 0.65f)
            lineTo(cx, h - 2f * density)
            close()
        }
        canvas.drawPath(pointer, pinPaint)
        canvas.drawCircle(cx, cy, r, pinPaint)
        canvas.drawCircle(cx, cy, r, borderPaint)
        drawSymbol(canvas, category, cx, cy, r * 0.52f)
        if (isBookmarked) {
            val sx = cx + r * 0.72f
            val sy = cy - r * 0.72f
            val sr = 4.6f * density
            canvas.drawCircle(sx, sy, sr, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BOOKMARK_GOLD })
            canvas.drawPath(buildStarPath(sx, sy, sr * 0.65f, sr * 0.3f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        }
        return bmp
    }

    private fun drawSymbol(canvas: Canvas, category: StoreCategory, cx: Float, cy: Float, r: Float) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = (r * 0.26f).coerceAtLeast(1.4f * density)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        when (category) {
            StoreCategory.CULTURE_ARTS -> {
                canvas.drawCircle(cx - r * 0.48f, cy + r * 0.2f, r * 0.26f, fill)
                canvas.drawCircle(cx, cy - r * 0.45f, r * 0.26f, fill)
                canvas.drawCircle(cx + r * 0.48f, cy + r * 0.2f, r * 0.26f, fill)
            }
            StoreCategory.BOOK_STATIONERY -> {
                val p = Path().apply {
                    moveTo(cx, cy - r * 0.55f)
                    lineTo(cx - r * 0.85f, cy - r * 0.7f)
                    lineTo(cx - r * 0.85f, cy + r * 0.55f)
                    lineTo(cx, cy + r * 0.7f)
                    lineTo(cx + r * 0.85f, cy + r * 0.55f)
                    lineTo(cx + r * 0.85f, cy - r * 0.7f)
                    close()
                }
                canvas.drawPath(p, stroke)
                canvas.drawLine(cx, cy - r * 0.55f, cx, cy + r * 0.7f, stroke)
            }
            StoreCategory.ACADEMY_EDU -> {
                canvas.drawPath(buildStarPath(cx, cy, r * 0.9f, r * 0.42f), fill)
            }
            StoreCategory.SPORTS_FITNESS -> {
                canvas.drawLine(cx - r * 0.72f, cy, cx + r * 0.72f, cy, stroke)
                canvas.drawLine(cx - r * 0.65f, cy - r * 0.48f, cx - r * 0.65f, cy + r * 0.48f, stroke)
                canvas.drawLine(cx + r * 0.65f, cy - r * 0.48f, cx + r * 0.65f, cy + r * 0.48f, stroke)
            }
            StoreCategory.HOBBY_GOODS -> {
                canvas.drawCircle(cx, cy, r * 0.7f, stroke)
                canvas.drawLine(cx - r * 0.62f, cy, cx + r * 0.62f, cy, stroke)
                canvas.drawLine(cx, cy - r * 0.62f, cx, cy + r * 0.62f, stroke)
            }
            StoreCategory.ACCOMMODATION -> {
                val house = Path().apply {
                    moveTo(cx, cy - r * 0.8f)
                    lineTo(cx + r * 0.8f, cy - r * 0.1f)
                    lineTo(cx + r * 0.56f, cy - r * 0.1f)
                    lineTo(cx + r * 0.56f, cy + r * 0.72f)
                    lineTo(cx - r * 0.56f, cy + r * 0.72f)
                    lineTo(cx - r * 0.56f, cy - r * 0.1f)
                    lineTo(cx - r * 0.8f, cy - r * 0.1f)
                    close()
                }
                canvas.drawPath(house, fill)
            }
            StoreCategory.TOUR_LEISURE -> {
                val tree = Path().apply {
                    moveTo(cx, cy - r * 0.88f)
                    lineTo(cx - r * 0.78f, cy + r * 0.48f)
                    lineTo(cx + r * 0.78f, cy + r * 0.48f)
                    close()
                }
                canvas.drawPath(tree, fill)
                canvas.drawLine(cx, cy + r * 0.48f, cx, cy + r * 0.88f, stroke)
            }
            StoreCategory.OTHER -> {
                canvas.drawCircle(cx, cy, r * 0.45f, fill)
            }
        }
    }

    private fun buildStarPath(cx: Float, cy: Float, outerR: Float, innerR: Float): Path {
        val path = Path()
        for (i in 0 until 10) {
            val angle = Math.toRadians((i * 36.0) - 90.0)
            val rad = if (i % 2 == 0) outerR else innerR
            val x = cx + (rad * cos(angle)).toFloat()
            val y = cy + (rad * sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    companion object {
        private const val STORES_LAYER_ID = "culture_stores_layer"
        private const val USER_LOCATION_LAYER_ID = "culture_user_location_layer"
        private const val SELECTED_STORE_LAYER_ID = "culture_selected_store_layer"
        private const val BOOKMARK_GOLD = 0xFFF59E0B.toInt()

        internal fun buildRenderSignature(
            displayMode: MapDisplayMode,
            zoom: Double,
            sigunguCounts: List<SigunguAggregate>,
            storesInBounds: List<Store>,
            coordinateGroups: List<SameLocationGroup>,
            clusterItems: List<ClusterItem>?,
            isSkyview: Boolean,
            fontScale: Float,
        ): String {
            val fontScaleBucket = (fontScale * 10f).toInt()
            val contentHash = when (displayMode) {
                MapDisplayMode.SIGUNGU_BADGE -> sigunguCounts.hashCode()
                MapDisplayMode.CLUSTER -> {
                    if (clusterItems != null) {
                        clusterItems.fold(clusterItems.size) { acc, item ->
                            val itemHash = when (item) {
                                is ClusterItem.Cluster -> {
                                    var h = item.id.hashCode()
                                    h = 31 * h + item.count
                                    h = 31 * h + (item.latitude * 10_000.0).toLong().hashCode()
                                    31 * h + (item.longitude * 10_000.0).toLong().hashCode()
                                }
                                is ClusterItem.Single -> {
                                    var h = item.store.id.hashCode()
                                    h = 31 * h + item.store.category.ordinal
                                    31 * h + if (item.store.isBookmarked) 1 else 0
                                }
                            }
                            31 * acc + itemHash
                        }
                    } else {
                        storesInBounds.fold((zoom * 10.0).toInt()) { acc, s ->
                            var h = 31 * acc + s.id.hashCode()
                            h = 31 * h + s.category.ordinal
                            31 * h + if (s.isBookmarked) 1 else 0
                        }
                    }
                }
                MapDisplayMode.INDIVIDUAL_PIN -> coordinateGroups.fold(coordinateGroups.size) { acc, group ->
                    val groupHash = group.stores.fold(group.key.hashCode()) { gAcc, s ->
                        var h = 31 * gAcc + s.id.hashCode()
                        h = 31 * h + s.name.hashCode()
                        h = 31 * h + s.category.ordinal
                        31 * h + if (s.isBookmarked) 1 else 0
                    }
                    31 * acc + groupHash
                }
            }
            val zoomBucket = if (displayMode == MapDisplayMode.CLUSTER) (zoom * 10.0).toInt() else zoom.toInt()
            return "${displayMode.name}:$zoomBucket:$isSkyview:$fontScaleBucket:$contentHash"
        }
    }
}
