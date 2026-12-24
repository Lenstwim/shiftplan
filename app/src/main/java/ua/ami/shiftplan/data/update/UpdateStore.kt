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
import java.util.UUID

private val Context.updateDataStore: DataStore<Preferences> by preferencesDataStore(name = "shiftplan_updates")

const val DEFAULT_MANIFEST_URL = UpdateTrust.OFFICIAL_MANIFEST_URL

data class UpdatePrefsState(
    val manifestUrl: String = UpdateTrust.OFFICIAL_MANIFEST_URL,
    val lastCheckedAtMillis: Long = 0L,
    val skippedVersionCode: Int = 0,
    val snoozedUntilMillis: Long = 0L,
    val appliedContentVersion: Int = 0,
    val cachedContentJson: String = "",
    val lastRunVersionCode: Int = 0,
    val maxSeenManifestVersion: Int = 0,
    val localDeviceId: String = "",
)

class UpdateStore(private val context: Context) {
    private object Keys {
        val LAST_CHECKED = longPreferencesKey("last_checked_at_millis")
        val SKIPPED_VERSION = intPreferencesKey("skipped_version_code")
        val SNOOZED_UNTIL = longPreferencesKey("snoozed_until_millis")
        val CONTENT_VERSION = intPreferencesKey("applied_content_version")
        val CONTENT_JSON = stringPreferencesKey("cached_content_json")
        val LAST_RUN_VERSION = intPreferencesKey("last_run_version_code")
        val MAX_SEEN_MANIFEST_VERSION = intPreferencesKey("max_seen_manifest_version")
        val LOCAL_DEVICE_ID = stringPreferencesKey("local_update_device_id")
    }

    // Repository URL is permanently pinned to UpdateTrust.OFFICIAL_MANIFEST_URL
    // so neither users nor external links can redirect updates to a malicious fork.
    val stateFlow: Flow<UpdatePrefsState> = context.updateDataStore.data.map { p ->
        UpdatePrefsState(
            manifestUrl = UpdateTrust.OFFICIAL_MANIFEST_URL,
            lastCheckedAtMillis = p[Keys.LAST_CHECKED] ?: 0L,
            skippedVersionCode = p[Keys.SKIPPED_VERSION] ?: 0,
            snoozedUntilMillis = p[Keys.SNOOZED_UNTIL] ?: 0L,
            appliedContentVersion = p[Keys.CONTENT_VERSION] ?: 0,
            cachedContentJson = p[Keys.CONTENT_JSON].orEmpty(),
            lastRunVersionCode = p[Keys.LAST_RUN_VERSION] ?: 0,
            maxSeenManifestVersion = p[Keys.MAX_SEEN_MANIFEST_VERSION] ?: 0,
            localDeviceId = p[Keys.LOCAL_DEVICE_ID].orEmpty(),
        )
    }

    suspend fun getState(): UpdatePrefsState = stateFlow.first()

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
            val current = p[Keys.CONTENT_VERSION] ?: 0
            if (version > current) {
                p[Keys.CONTENT_VERSION] = version
                p[Keys.CONTENT_JSON] = json
            }
        }
    }

    suspend fun setLastRunVersionCode(versionCode: Int) {
        context.updateDataStore.edit { p -> p[Keys.LAST_RUN_VERSION] = versionCode }
    }

    suspend fun recordSeenManifestVersion(versionCode: Int) {
        context.updateDataStore.edit { p ->
            val current = p[Keys.MAX_SEEN_MANIFEST_VERSION] ?: 0
            if (versionCode > current) {
                p[Keys.MAX_SEEN_MANIFEST_VERSION] = versionCode
            }
        }
    }

    /**
     * Lazily generates and persists a random local-only UUID for targeted test updates.
     * Never sent over the network; compared only locally against signed update-manifest.json.
     */
    suspend fun getOrCreateLocalDeviceId(): String {
        var resolved = ""
        context.updateDataStore.edit { p ->
            val existing = p[Keys.LOCAL_DEVICE_ID].orEmpty().trim()
            if (existing.isNotEmpty()) {
                resolved = existing
            } else {
                resolved = UUID.randomUUID().toString()
                p[Keys.LOCAL_DEVICE_ID] = resolved
            }
        }
        return resolved
    }
}
