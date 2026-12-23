package ua.ami.shiftplan.data.update

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.updateDataStore: DataStore<Preferences> by preferencesDataStore(name = "shiftplan_updates")

data class UpdatePrefsState(
    val manifestUrl: String = "",
    val lastCheckedAtMillis: Long = 0L,
    val skippedVersionCode: Int = 0,
    val snoozedUntilMillis: Long = 0L,
    val appliedContentVersion: Int = 0,
    val cachedContentJson: String = "",
)

class UpdateStore(private val context: Context) {
    private object Keys {
        val MANIFEST_URL = stringPreferencesKey("manifest_url")
        val LAST_CHECKED = longPreferencesKey("last_checked_at_millis")
        val SKIPPED_VERSION = intPreferencesKey("skipped_version_code")
        val SNOOZED_UNTIL = longPreferencesKey("snoozed_until_millis")
        val CONTENT_VERSION = intPreferencesKey("applied_content_version")
        val CONTENT_JSON = stringPreferencesKey("cached_content_json")
    }

    val stateFlow: Flow<UpdatePrefsState> = context.updateDataStore.data.map { p ->
        UpdatePrefsState(
            manifestUrl = p[Keys.MANIFEST_URL].orEmpty(),
            lastCheckedAtMillis = p[Keys.LAST_CHECKED] ?: 0L,
            skippedVersionCode = p[Keys.SKIPPED_VERSION] ?: 0,
            snoozedUntilMillis = p[Keys.SNOOZED_UNTIL] ?: 0L,
            appliedContentVersion = p[Keys.CONTENT_VERSION] ?: 0,
            cachedContentJson = p[Keys.CONTENT_JSON].orEmpty(),
        )
    }

    suspend fun getState(): UpdatePrefsState = stateFlow.first()

    suspend fun setManifestUrl(rawUrl: String) {
        val normalized = UpdatePlanner.normalizeManifestUrl(rawUrl)
        context.updateDataStore.edit { p ->
            p[Keys.MANIFEST_URL] = normalized
            p[Keys.LAST_CHECKED] = 0L
        }
    }

    suspend fun setLastChecked(timestampMillis: Long) {
        context.updateDataStore.edit { p -> p[Keys.LAST_CHECKED] = timestampMillis }
    }

    suspend fun setSkippedVersion(versionCode: Int) {
        context.updateDataStore.edit { p -> p[Keys.SKIPPED_VERSION] = versionCode }
    }

    suspend fun setSnoozedUntil(timestampMillis: Long) {
        context.updateDataStore.edit { p -> p[Keys.SNOOZED_UNTIL] = timestampMillis }
    }

    suspend fun saveContentCache(version: Int, json: String) {
        context.updateDataStore.edit { p ->
            p[Keys.CONTENT_VERSION] = version
            p[Keys.CONTENT_JSON] = json
        }
    }
}
