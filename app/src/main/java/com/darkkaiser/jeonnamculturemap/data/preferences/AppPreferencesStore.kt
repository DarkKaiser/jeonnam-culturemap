package com.darkkaiser.jeonnamculturemap.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.darkkaiser.jeonnamculturemap.domain.model.AppThemeMode
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.MapVisualStyle
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.appPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "culture_app_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

interface AppPreferences {
    val themeModeFlow: Flow<AppThemeMode>
    val externalMapPreferenceFlow: Flow<ExternalMapPreference>
    val mapVisualStyleFlow: Flow<MapVisualStyle>
    val cardIssuerFilterFlow: Flow<CardIssuerFilter>
    val travelModeFlow: Flow<TravelMode>

    suspend fun setThemeMode(mode: AppThemeMode)
    suspend fun setExternalMapPreference(pref: ExternalMapPreference)
    suspend fun setMapVisualStyle(style: MapVisualStyle)
    suspend fun setCardIssuerFilter(filter: CardIssuerFilter)
    suspend fun setTravelMode(mode: TravelMode)
}

@Singleton
class AppPreferencesStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : AppPreferences {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val EXTERNAL_MAP = stringPreferencesKey("external_map")
        val MAP_VISUAL_STYLE = stringPreferencesKey("map_visual_style")
        val CARD_ISSUER_FILTER = stringPreferencesKey("card_issuer_filter")
        val TRAVEL_MODE = stringPreferencesKey("travel_mode")
    }

    private val safeData: Flow<Preferences> = context.appPrefsDataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    override val themeModeFlow: Flow<AppThemeMode> = safeData.map { prefs ->
        AppThemeMode.fromCode(prefs[Keys.THEME_MODE])
    }

    override val externalMapPreferenceFlow: Flow<ExternalMapPreference> = safeData.map { prefs ->
        ExternalMapPreference.fromCode(prefs[Keys.EXTERNAL_MAP])
    }

    override val mapVisualStyleFlow: Flow<MapVisualStyle> = safeData.map { prefs ->
        MapVisualStyle.fromCode(prefs[Keys.MAP_VISUAL_STYLE])
    }

    override val cardIssuerFilterFlow: Flow<CardIssuerFilter> = safeData.map { prefs ->
        CardIssuerFilter.fromCode(prefs[Keys.CARD_ISSUER_FILTER])
    }

    override val travelModeFlow: Flow<TravelMode> = safeData.map { prefs ->
        TravelMode.fromCode(prefs[Keys.TRAVEL_MODE])
    }

    override suspend fun setThemeMode(mode: AppThemeMode) {
        context.appPrefsDataStore.edit { it[Keys.THEME_MODE] = mode.code }
    }

    override suspend fun setExternalMapPreference(pref: ExternalMapPreference) {
        context.appPrefsDataStore.edit { it[Keys.EXTERNAL_MAP] = pref.code }
    }

    override suspend fun setMapVisualStyle(style: MapVisualStyle) {
        context.appPrefsDataStore.edit { it[Keys.MAP_VISUAL_STYLE] = style.code }
    }

    override suspend fun setCardIssuerFilter(filter: CardIssuerFilter) {
        context.appPrefsDataStore.edit { it[Keys.CARD_ISSUER_FILTER] = filter.code }
    }

    override suspend fun setTravelMode(mode: TravelMode) {
        context.appPrefsDataStore.edit { it[Keys.TRAVEL_MODE] = mode.code }
    }
}
