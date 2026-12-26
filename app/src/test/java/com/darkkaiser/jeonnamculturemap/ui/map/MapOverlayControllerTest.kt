package com.darkkaiser.jeonnamculturemap.ui.map

import com.darkkaiser.jeonnamculturemap.domain.model.MapDisplayMode
import com.darkkaiser.jeonnamculturemap.domain.model.SameLocationGroup
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import com.darkkaiser.jeonnamculturemap.domain.util.ClusterItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MapOverlayControllerTest {

    private fun store(
        id: String,
        name: String = "매장 $id",
        lat: Double = 34.95,
        lng: Double = 127.48,
        bookmarked: Boolean = false,
    ): Store = Store(
        id = id,
        name = name,
        category = StoreCategory.CULTURE_ARTS,
        rawCategory = "영화관",
        sigungu = "순천시",
        address = "전라남도 순천시",
        phone = null,
        supportGwangju = true,
        supportNh = false,
        latitude = lat,
        longitude = lng,
        isBookmarked = bookmarked,
    )

    @Test
    fun `첫 매장과 개수가 동일해도 다른 매장으로 교체되면 렌더 시그니처가 달라진다`() {
        val s1 = store("a", lat = 34.9500, lng = 127.4800)
        val s2 = store("b", lat = 34.9510, lng = 127.4810)
        val s3 = store("c", lat = 34.9520, lng = 127.4820)

        val groupsBefore = listOf(
            SameLocationGroup("1", s1.latitude!!, s1.longitude!!, listOf(s1)),
            SameLocationGroup("2", s2.latitude!!, s2.longitude!!, listOf(s2)),
        )
        val groupsAfter = listOf(
            SameLocationGroup("1", s1.latitude!!, s1.longitude!!, listOf(s1)),
            SameLocationGroup("3", s3.latitude!!, s3.longitude!!, listOf(s3)),
        )

        val sigBefore = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.INDIVIDUAL_PIN,
            zoom = 15.0,
            sigunguCounts = emptyList(),
            storesInBounds = listOf(s1, s2),
            coordinateGroups = groupsBefore,
            clusterItems = null,
            isSkyview = false,
            fontScale = 1.0f,
        )
        val sigAfter = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.INDIVIDUAL_PIN,
            zoom = 15.0,
            sigunguCounts = emptyList(),
            storesInBounds = listOf(s1, s3),
            coordinateGroups = groupsAfter,
            clusterItems = null,
            isSkyview = false,
            fontScale = 1.0f,
        )

        assertNotEquals(sigBefore, sigAfter)
    }

    @Test
    fun `클러스터 모드에서 소수점 줌이나 클러스터 구성이 바뀌면 시그니처가 달라진다`() {
        val clusterA = listOf(ClusterItem.Cluster("1:1", 34.95, 127.48, 12))
        val clusterB = listOf(ClusterItem.Cluster("1:2", 34.96, 127.49, 12))

        val sig1 = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.CLUSTER,
            zoom = 13.1,
            sigunguCounts = emptyList(),
            storesInBounds = emptyList(),
            coordinateGroups = emptyList(),
            clusterItems = clusterA,
            isSkyview = false,
            fontScale = 1.0f,
        )
        val sig2 = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.CLUSTER,
            zoom = 13.8,
            sigunguCounts = emptyList(),
            storesInBounds = emptyList(),
            coordinateGroups = emptyList(),
            clusterItems = clusterA,
            isSkyview = false,
            fontScale = 1.0f,
        )
        val sig3 = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.CLUSTER,
            zoom = 13.1,
            sigunguCounts = emptyList(),
            storesInBounds = emptyList(),
            coordinateGroups = emptyList(),
            clusterItems = clusterB,
            isSkyview = false,
            fontScale = 1.0f,
        )

        assertNotEquals(sig1, sig2)
        assertNotEquals(sig1, sig3)
    }

    @Test
    fun `동일 입력에는 동일 시그니처를 반환하고 fontScale 변경 시 달라진다`() {
        val s1 = store("a")
        val groups = listOf(SameLocationGroup("1", s1.latitude!!, s1.longitude!!, listOf(s1)))

        val sig1 = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.INDIVIDUAL_PIN,
            zoom = 15.0,
            sigunguCounts = emptyList(),
            storesInBounds = listOf(s1),
            coordinateGroups = groups,
            clusterItems = null,
            isSkyview = false,
            fontScale = 1.0f,
        )
        val sigSame = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.INDIVIDUAL_PIN,
            zoom = 15.0,
            sigunguCounts = emptyList(),
            storesInBounds = listOf(s1),
            coordinateGroups = groups,
            clusterItems = null,
            isSkyview = false,
            fontScale = 1.0f,
        )
        val sigLargeFont = MapOverlayController.buildRenderSignature(
            displayMode = MapDisplayMode.INDIVIDUAL_PIN,
            zoom = 15.0,
            sigunguCounts = emptyList(),
            storesInBounds = listOf(s1),
            coordinateGroups = groups,
            clusterItems = null,
            isSkyview = false,
            fontScale = 1.3f,
        )

        assertEquals(sig1, sigSame)
        assertNotEquals(sig1, sigLargeFont)
    }
}
