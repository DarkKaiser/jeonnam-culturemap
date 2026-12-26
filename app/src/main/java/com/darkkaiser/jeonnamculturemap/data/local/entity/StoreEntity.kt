package com.darkkaiser.jeonnamculturemap.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.darkkaiser.jeonnamculturemap.domain.model.Store
import com.darkkaiser.jeonnamculturemap.domain.model.StoreCategory

@Entity(
    tableName = "stores",
    indices = [
        Index(value = ["sigungu"]),
        Index(value = ["category"]),
        Index(value = ["supportGwangju", "supportNh"]),
        Index(value = ["latitude", "longitude"]),
    ],
)
data class StoreEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val category: String,
    val rawCategory: String,
    val sigungu: String,
    val address: String,
    val phone: String?,
    val supportGwangju: Boolean,
    val supportNh: Boolean,
    val latitude: Double?,
    val longitude: Double?,
    val searchIndex: String,
) {
    fun toDomain(
        isBookmarked: Boolean = false,
        distanceMeters: Double? = null,
    ): Store = Store(
        id = id,
        name = name,
        category = StoreCategory.fromCode(category),
        rawCategory = rawCategory,
        sigungu = sigungu,
        address = address,
        phone = phone,
        supportGwangju = supportGwangju,
        supportNh = supportNh,
        latitude = latitude,
        longitude = longitude,
        isBookmarked = isBookmarked,
        distanceMeters = distanceMeters,
    )

    companion object {
        fun normalizeSearchToken(input: String): String =
            input.lowercase().replace(Regex("\\s+"), "")

        fun escapeLikeToken(input: String): String =
            normalizeSearchToken(input)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")

        fun buildSearchIndex(
            name: String,
            category: StoreCategory,
            rawCategory: String,
            sigungu: String,
            address: String,
        ): String {
            return normalizeSearchToken(
                "$name ${category.displayName} $rawCategory $sigungu $address",
            )
        }
    }
}
