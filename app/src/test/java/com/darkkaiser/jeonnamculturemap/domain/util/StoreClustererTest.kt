package com.darkkaiser.jeonnamculturemap.domain.util

import com.darkkaiser.jeonnamculturemap.domain.model.MapDisplayMode
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreClustererTest {
    private fun fakeStore(id: String, lat: Double, lng: Double) = Store(
        id = id,
        name = "매장 $id",
        category = StoreCategory.CULTURE_ARTS,
        rawCategory = "영화관",
        sigungu = "순천시",
        address = "전라남도 순천시 장명로 30",
        phone = null,
        supportGwangju = true,
        supportNh = true,
        latitude = lat,
        longitude = lng,
    )

    @Test
    fun `동일 좌표 매장 2곳을 묶음 핀 그룹으로 합친다`() {
        val groups = StoreClusterer.groupSameLocations(
            listOf(
                fakeStore("1", 34.95060, 127.48720),
                fakeStore("2", 34.95060, 127.48720),
                fakeStore("3", 34.96000, 127.49000),
            ),
        )
        assertEquals(2, groups.size)
        assertTrue(groups.first().isMultiStore)
        assertEquals(2, groups.first().stores.size)
    }

    @Test
    fun `줌 레벨에 따라 3단계 표시 모드가 전환된다`() {
        assertEquals(MapDisplayMode.SIGUNGU_BADGE, ZoomDisplayPolicy.resolve(10.5, 500))
        assertEquals(MapDisplayMode.CLUSTER, ZoomDisplayPolicy.resolve(12.5, 100))
        assertEquals(MapDisplayMode.INDIVIDUAL_PIN, ZoomDisplayPolicy.resolve(15.0, 100))
    }
}
