package com.darkkaiser.jeonnamculturemap.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.darkkaiser.jeonnamculturemap.domain.model.AppThemeMode
import com.darkkaiser.jeonnamculturemap.domain.model.CardIssuerFilter
import com.darkkaiser.jeonnamculturemap.domain.model.ExternalMapPreference
import com.darkkaiser.jeonnamculturemap.domain.model.MapVisualStyle
import com.darkkaiser.jeonnamculturemap.domain.model.TravelMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.appPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "culture_app_preferences",
)

@Singleton
class AppPreferencesStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val EXTERNAL_MAP = stringPreferencesKey("external_map")
        val MAP_VISUAL_STYLE = stringPreferencesKey("map_visual_style")
        val CARD_ISSUER_FILTER = stringPreferencesKey("card_issuer_filter")
        val TRAVEL_MODE = stringPreferencesKey("travel_mode")
    }

    val themeModeFlow: Flow<AppThemeMode> = context.appPrefsDataStore.data.map { prefs ->
        AppThemeMode.fromCode(prefs[Keys.THEME_MODE])
    }

    val externalMapPreferenceFlow: Flow<ExternalMapPreference> = context.appPrefsDataStore.data.map { prefs ->
        ExternalMapPreference.fromCode(prefs[Keys.EXTERNAL_MAP])
    }

    val mapVisualStyleFlow: Flow<MapVisualStyle> = context.appPrefsDataStore.data.map { prefs ->
        MapVisualStyle.fromCode(prefs[Keys.MAP_VISUAL_STYLE])
    }

    val cardIssuerFilterFlow: Flow<CardIssuerFilter> = context.appPrefsDataStore.data.map { prefs ->
        CardIssuerFilter.fromCode(prefs[Keys.CARD_ISSUER_FILTER])
    }

    val travelModeFlow: Flow<TravelMode> = context.appPrefsDataStore.data.map { prefs ->
        TravelMode.fromCode(prefs[Keys.TRAVEL_MODE])
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.appPrefsDataStore.edit { it[Keys.THEME_MODE] = mode.code }
    }

    suspend fun setExternalMapPreference(pref: ExternalMapPreference) {
        context.appPrefsDataStore.edit { it[Keys.EXTERNAL_MAP] = pref.code }
    }

    suspend fun setMapVisualStyle(style: MapVisualStyle) {
        context.appPrefsDataStore.edit { it[Keys.MAP_VISUAL_STYLE] = style.code }
    }

    suspend fun setCardIssuerFilter(filter: CardIssuerFilter) {
        context.appPrefsDataStore.edit { it[Keys.CARD_ISSUER_FILTER] = filter.code }
    }

    suspend fun setTravelMode(mode: TravelMode) {
        context.appPrefsDataStore.edit { it[Keys.TRAVEL_MODE] = mode.code }
    }
}
