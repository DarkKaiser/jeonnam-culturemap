package com.darkkaiser.jeonnamculturemap.ui.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalMapIntentsTest {

    @Test
    fun `HTTPS 스킴과 유효한 호스트를 가진 URL만 허용한다`() {
        assertTrue(ExternalMapIntents.isAllowedWebUrl("https://www.gov.kr/portal/rcvfvrSvc/dtlEx/646000000202"))
        assertTrue(ExternalMapIntents.isAllowedWebUrl("  HTTPS://www.kjbank.com  "))

        assertFalse(ExternalMapIntents.isAllowedWebUrl(""))
        assertFalse(ExternalMapIntents.isAllowedWebUrl("   "))
        assertFalse(ExternalMapIntents.isAllowedWebUrl("http://www.kjbank.com"))
        assertFalse(ExternalMapIntents.isAllowedWebUrl("intent://scan/#Intent;end"))
        assertFalse(ExternalMapIntents.isAllowedWebUrl("file:///etc/hosts"))
        assertFalse(ExternalMapIntents.isAllowedWebUrl("javascript:alert(1)"))
        assertFalse(ExternalMapIntents.isAllowedWebUrl("tel:1588-3388"))
        assertFalse(ExternalMapIntents.isAllowedWebUrl("https:///missing-host"))
    }
}
