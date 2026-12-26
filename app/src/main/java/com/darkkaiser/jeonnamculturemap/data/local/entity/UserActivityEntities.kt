package com.darkkaiser.jeonnamculturemap.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey
    val storeId: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "recent_searches")
data class RecentSearchEntity(
    @PrimaryKey
    val query: String,
    val searchedAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "store_notes")
data class StoreNoteEntity(
    @PrimaryKey
    val storeId: String,
    val note: String,
    val updatedAtMillis: Long = System.currentTimeMillis(),
)
