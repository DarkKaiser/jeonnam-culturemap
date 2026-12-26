package com.darkkaiser.jeonnamculturemap.di

import android.content.Context
import androidx.room.Room
import com.darkkaiser.jeonnamculturemap.BuildConfig
import com.darkkaiser.jeonnamculturemap.data.local.AppDatabase
import com.darkkaiser.jeonnamculturemap.data.local.UserActivityDatabase
import com.darkkaiser.jeonnamculturemap.data.local.dao.StoreDao
import com.darkkaiser.jeonnamculturemap.data.local.dao.UserActivityDao
import com.darkkaiser.jeonnamculturemap.data.preferences.AppPreferences
import com.darkkaiser.jeonnamculturemap.data.preferences.AppPreferencesStore
import com.darkkaiser.jeonnamculturemap.data.repository.StoreRepositoryImpl
import com.darkkaiser.jeonnamculturemap.data.sync.AssetSeedJsonProvider
import com.darkkaiser.jeonnamculturemap.data.sync.DataStoreSyncMetadataStore
import com.darkkaiser.jeonnamculturemap.data.sync.LocalStoreWriter
import com.darkkaiser.jeonnamculturemap.data.sync.RoomLocalStoreWriter
import com.darkkaiser.jeonnamculturemap.data.sync.SeedJsonProvider
import com.darkkaiser.jeonnamculturemap.data.sync.StoreSyncManager
import com.darkkaiser.jeonnamculturemap.data.sync.SyncMetadataStore
import com.darkkaiser.jeonnamculturemap.domain.repository.StoreRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class DefaultDispatcher

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryBindingsModule {
    @Binds
    @Singleton
    abstract fun bindStoreRepository(impl: StoreRepositoryImpl): StoreRepository

    @Binds
    @Singleton
    abstract fun bindLocalStoreWriter(impl: RoomLocalStoreWriter): LocalStoreWriter

    @Binds
    @Singleton
    abstract fun bindSeedJsonProvider(impl: AssetSeedJsonProvider): SeedJsonProvider

    @Binds
    @Singleton
    abstract fun bindSyncMetadataStore(impl: DataStoreSyncMetadataStore): SyncMetadataStore

    @Binds
    @Singleton
    abstract fun bindAppPreferences(impl: AppPreferencesStore): AppPreferences
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @DefaultDispatcher
    fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.DB_NAME)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides
    @Singleton
    fun provideUserActivityDatabase(@ApplicationContext context: Context): UserActivityDatabase =
        Room.databaseBuilder(
            context,
            UserActivityDatabase::class.java,
            UserActivityDatabase.DB_NAME,
        ).build()

    @Provides
    fun provideStoreDao(db: AppDatabase): StoreDao = db.storeDao()

    @Provides
    fun provideUserActivityDao(db: UserActivityDatabase): UserActivityDao = db.userActivityDao()

    @Provides
    @Singleton
    fun provideStoreSyncManager(
        @ApplicationContext context: Context,
        localWriter: LocalStoreWriter,
        metadataStore: SyncMetadataStore,
        seedProvider: SeedJsonProvider,
        okHttpClient: OkHttpClient,
        json: Json,
    ): StoreSyncManager = StoreSyncManager(
        localWriter = localWriter,
        metadataStore = metadataStore,
        seedProvider = seedProvider,
        okHttpClient = okHttpClient,
        json = json,
        manifestUrl = BuildConfig.DATA_MANIFEST_URL,
        tempDir = context.cacheDir,
    )
}
