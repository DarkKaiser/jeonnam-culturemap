package com.darkkaiser.jeonnamculturemap.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.darkkaiser.jeonnamculturemap.data.local.dao.StoreDao
import com.darkkaiser.jeonnamculturemap.data.local.entity.StoreEntity

@Database(
    entities = [StoreEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun storeDao(): StoreDao

    companion object {
        const val DB_NAME = "culture_stores.db"
    }
}
