package com.darkkaiser.jeonnamculturemap.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSettingsModelsTest {

    @Test
    fun travelModeFromCode_parsesKnownValuesCaseInsensitively() {
        assertEquals(TravelMode.CAR, TravelMode.fromCode("CAR"))
        assertEquals(TravelMode.PUBLIC_TRANSIT, TravelMode.fromCode("public_transit"))
        assertEquals(TravelMode.WALK, TravelMode.fromCode(" walk "))
    }

    @Test
    fun travelModeFromCode_fallsBackToCarForNullOrUnknown() {
        assertEquals(TravelMode.CAR, TravelMode.fromCode(null))
        assertEquals(TravelMode.CAR, TravelMode.fromCode(""))
        assertEquals(TravelMode.CAR, TravelMode.fromCode("BIKE"))
    }

    @Test
    fun bookmarkSortOptionNext_cyclesRecentDistanceName() {
        assertEquals(BookmarkSortOption.DISTANCE, BookmarkSortOption.RECENT.next())
        assertEquals(BookmarkSortOption.NAME, BookmarkSortOption.DISTANCE.next())
        assertEquals(BookmarkSortOption.RECENT, BookmarkSortOption.NAME.next())
    }
}
