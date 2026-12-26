package com.darkkaiser.jeonnamculturemap.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.darkkaiser.jeonnamculturemap.data.local.entity.BookmarkEntity
import com.darkkaiser.jeonnamculturemap.data.local.entity.RecentSearchEntity
import com.darkkaiser.jeonnamculturemap.data.local.entity.StoreNoteEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface UserActivityDao {
    @Query("SELECT storeId FROM bookmarks ORDER BY createdAtMillis DESC")
    fun observeBookmarkedIds(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM bookmarks")
    fun observeBookmarkCount(): Flow<Int>

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE storeId = :storeId)")
    suspend fun isBookmarked(storeId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE storeId = :storeId")
    suspend fun deleteBookmark(storeId: String)

    @Transaction
    suspend fun toggleBookmark(storeId: String): Boolean {
        return if (isBookmarked(storeId)) {
            deleteBookmark(storeId)
            false
        } else {
            insertBookmark(BookmarkEntity(storeId))
            true
        }
    }

    @Query("SELECT * FROM store_notes")
    fun observeAllNotes(): Flow<List<StoreNoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: StoreNoteEntity)

    @Query("DELETE FROM store_notes WHERE storeId = :storeId")
    suspend fun deleteNote(storeId: String)

    @Query("SELECT query FROM recent_searches ORDER BY searchedAtMillis DESC LIMIT 15")
    fun observeRecentSearches(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecentSearch(item: RecentSearchEntity)

    @Query("DELETE FROM recent_searches WHERE query = :query")
    suspend fun deleteRecentSearch(query: String)

    @Query("DELETE FROM recent_searches")
    suspend fun clearRecentSearches()
}
