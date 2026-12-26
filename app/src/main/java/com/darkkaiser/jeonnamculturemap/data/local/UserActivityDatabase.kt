package com.darkkaiser.jeonnamculturemap.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.darkkaiser.jeonnamculturemap.data.local.dao.UserActivityDao
import com.darkkaiser.jeonnamculturemap.data.local.entity.BookmarkEntity
import com.darkkaiser.jeonnamculturemap.data.local.entity.RecentSearchEntity
import com.darkkaiser.jeonnamculturemap.data.local.entity.StoreNoteEntity

@Database(
    entities = [BookmarkEntity::class, RecentSearchEntity::class, StoreNoteEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class UserActivityDatabase : RoomDatabase() {
    abstract fun userActivityDao(): UserActivityDao

    companion object {
        const val DB_NAME = "culture_user_activity.db"
    }
}
