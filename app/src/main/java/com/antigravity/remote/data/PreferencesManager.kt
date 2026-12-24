package com.antigravity.remote.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "antigravity_settings")

data class AppPreferences(
    val currentUrl: String = PreferencesManager.DEFAULT_URL,
    val isDesktopMode: Boolean = false,
    val keepScreenOn: Boolean = false,
    val urlHistory: List<String> = listOf(
        PreferencesManager.DEFAULT_URL,
        PreferencesManager.REMOTE_AGENTS_URL
    )
)

class PreferencesManager(private val context: Context) {

    companion object {
        const val DEFAULT_URL = "https://antigravity.google.com/"
        const val REMOTE_AGENTS_URL = "https://antigravity.google.com/remote/"
        private val KEY_CURRENT_URL = stringPreferencesKey("current_url")
        private val KEY_DESKTOP_MODE = booleanPreferencesKey("desktop_mode")
        private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        private val KEY_URL_HISTORY = stringPreferencesKey("url_history")
        private const val HISTORY_DELIMITER = "|"
        private const val MAX_HISTORY_SIZE = 8
    }

    val appPreferences: Flow<AppPreferences> = context.dataStore.data.map { prefs ->
        val rawHistory = prefs[KEY_URL_HISTORY].orEmpty()
        val parsedHistory = if (rawHistory.isBlank()) {
            listOf(DEFAULT_URL, REMOTE_AGENTS_URL)
        } else {
            rawHistory.split(HISTORY_DELIMITER).filter { it.isNotBlank() }
        }
        AppPreferences(
            currentUrl = prefs[KEY_CURRENT_URL] ?: DEFAULT_URL,
            isDesktopMode = prefs[KEY_DESKTOP_MODE] ?: false,
            keepScreenOn = prefs[KEY_KEEP_SCREEN_ON] ?: false,
            urlHistory = parsedHistory
        )
    }

    val currentUrl: Flow<String> = appPreferences.map { it.currentUrl }

    val isDesktopMode: Flow<Boolean> = appPreferences.map { it.isDesktopMode }

    val keepScreenOn: Flow<Boolean> = appPreferences.map { it.keepScreenOn }

    val urlHistory: Flow<List<String>> = appPreferences.map { it.urlHistory }

    suspend fun setCurrentUrl(url: String) {
        val cleanUrl = url.trim().ifEmpty { DEFAULT_URL }
        context.dataStore.edit { prefs ->
            prefs[KEY_CURRENT_URL] = cleanUrl
            val currentList = prefs[KEY_URL_HISTORY]
                ?.split(HISTORY_DELIMITER)
                ?.filter { it.isNotBlank() && it != cleanUrl }
                .orEmpty()
            val updatedList = (listOf(cleanUrl) + currentList).take(MAX_HISTORY_SIZE)
            prefs[KEY_URL_HISTORY] = updatedList.joinToString(HISTORY_DELIMITER)
        }
    }

    suspend fun setDesktopMode(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_DESKTOP_MODE] = enabled
        }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_KEEP_SCREEN_ON] = enabled
        }
    }

    suspend fun resetToDefault() {
        setCurrentUrl(DEFAULT_URL)
    }

    suspend fun clearHistory() {
        context.dataStore.edit { prefs ->
            prefs[KEY_URL_HISTORY] = listOf(DEFAULT_URL, REMOTE_AGENTS_URL).joinToString(HISTORY_DELIMITER)
        }
    }
}
