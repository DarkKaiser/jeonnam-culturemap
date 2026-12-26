package com.darkkaiser.jeonnamculturemap.data.local.entity

import org.junit.Assert.assertEquals
import org.junit.Test

class StoreEntityTest {

    @Test
    fun `LIKE 검색 토큰은 공백 제거 소문자화 후 와일드카드 특수문자를 이스케이프한다`() {
        assertEquals("cgv순천", StoreEntity.escapeLikeToken("  CGV 순천 "))
        assertEquals("100\\%할인\\_쿠폰\\\\테스트", StoreEntity.escapeLikeToken("100% 할인_쿠폰\\테스트"))
        assertEquals("", StoreEntity.escapeLikeToken("   "))
    }
}
