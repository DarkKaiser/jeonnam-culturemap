package com.darkkaiser.jeonnamculturemap.domain.util

import com.darkkaiser.jeonnamculturemap.domain.model.MapDisplayMode
import com.darkkaiser.jeonnamculturemap.domain.model.SameLocationGroup
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToLong

sealed interface ClusterItem {
    data class Single(val store: Store) : ClusterItem
    data class Cluster(
        val id: String,
        val latitude: Double,
        val longitude: Double,
        val count: Int,
    ) : ClusterItem
}

object ZoomDisplayPolicy {
    const val SIGUNGU_MAX_ZOOM = 11.0
    private const val CLUSTER_MAX_ZOOM = 14.2
    private const val INDIVIDUAL_PIN_MAX_COUNT = 250

    fun isSigunguZoom(zoom: Double): Boolean = zoom <= SIGUNGU_MAX_ZOOM

    fun resolve(zoom: Double, visibleStoreCount: Int): MapDisplayMode {
        return when {
            isSigunguZoom(zoom) -> MapDisplayMode.SIGUNGU_BADGE
            zoom <= CLUSTER_MAX_ZOOM && visibleStoreCount > INDIVIDUAL_PIN_MAX_COUNT -> MapDisplayMode.CLUSTER
            zoom <= 13.0 && visibleStoreCount > 40 -> MapDisplayMode.CLUSTER
            else -> MapDisplayMode.INDIVIDUAL_PIN
        }
    }
}

object StoreClusterer {
    fun groupSameLocations(stores: List<Store>): List<SameLocationGroup> {
        val grouped = LinkedHashMap<String, MutableList<Store>>()
        for (store in stores) {
            val lat = store.latitude ?: continue
            val lng = store.longitude ?: continue
            val latKey = (lat * 100_000.0).roundToLong()
            val lngKey = (lng * 100_000.0).roundToLong()
            val key = "$latKey:$lngKey"
            grouped.getOrPut(key) { mutableListOf() }.add(store)
        }
        return grouped.map { (key, list) ->
            val first = list.first()
            SameLocationGroup(
                key = key,
                latitude = first.latitude!!,
                longitude = first.longitude!!,
                stores = list,
            )
        }
    }

    fun cluster(stores: List<Store>, zoom: Double): List<ClusterItem> {
        val cellSize = 0.045 * 2.0.pow((12.0 - zoom).coerceIn(-3.0, 3.0))
        val buckets = LinkedHashMap<Pair<Long, Long>, MutableList<Store>>()
        for (store in stores) {
            val lat = store.latitude ?: continue
            val lng = store.longitude ?: continue
            val gx = floor(lat / cellSize).toLong()
            val gy = floor(lng / cellSize).toLong()
            buckets.getOrPut(gx to gy) { mutableListOf() }.add(store)
        }
        return buckets.map { (cell, list) ->
            if (list.size == 1) {
                ClusterItem.Single(list.first())
            } else {
                val avgLat = list.mapNotNull { it.latitude }.average()
                val avgLng = list.mapNotNull { it.longitude }.average()
                ClusterItem.Cluster(
                    id = "${cell.first}:${cell.second}",
                    latitude = avgLat,
                    longitude = avgLng,
                    count = list.size,
                )
            }
        }
    }
}
