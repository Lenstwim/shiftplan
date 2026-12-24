package ua.ami.shiftplan.data.device

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.deviceDataStore: DataStore<Preferences> by preferencesDataStore(name = "shiftplan_device")

@Serializable
data class InboxMessage(
    val id: String,
    val type: String = "news",
    val title: String = "",
    val body: String = "",
    val url: String = "",
    val versionCode: Int? = null,
    val important: Boolean = false,
    val sendAtMillis: Long = 0L,
    val expiresAtMillis: Long? = null,
    val read: Boolean = false,
)

@Serializable
data class DeviceState(
    val consentDecided: Boolean = false,
    val consentGranted: Boolean = false,
    val deviceUuid: String = "",
    val encryptedTokenBlob: String = "",
    val lastInboxCheckMillis: Long = 0L,
    val messages: List<InboxMessage> = emptyList(),
    val notifiedMessageIds: Set<String> = emptySet(),
)

/**
 * Stores device registration metadata and Keystore-encrypted device token in a dedicated
 * DataStore excluded from Android Auto Backup / device transfer via backup_rules.xml and
 * data_extraction_rules.xml.
 */
class DeviceStore(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val STATE_JSON = stringPreferencesKey("device_state_json")
    }

    val stateFlow: Flow<DeviceState> = context.deviceDataStore.data.map { prefs ->
        val raw = prefs[Keys.STATE_JSON]
        if (raw.isNullOrBlank()) DeviceState()
        else runCatching { json.decodeFromString<DeviceState>(raw) }.getOrDefault(DeviceState())
    }

    suspend fun getState(): DeviceState = stateFlow.first()

    suspend fun update(transform: (DeviceState) -> DeviceState) {
        context.deviceDataStore.edit { prefs ->
            val raw = prefs[Keys.STATE_JSON]
            val current = if (raw.isNullOrBlank()) DeviceState()
            else runCatching { json.decodeFromString<DeviceState>(raw) }.getOrDefault(DeviceState())
            prefs[Keys.STATE_JSON] = json.encodeToString(transform(current))
        }
    }

    suspend fun saveCredentials(uuid: String, rawToken: String) {
        val blob = encryptToken(rawToken)
        update { cur ->
            cur.copy(
                consentDecided = true,
                consentGranted = true,
                deviceUuid = uuid,
                encryptedTokenBlob = blob,
            )
        }
    }

    suspend fun getDecryptedToken(): String? {
        val blob = getState().encryptedTokenBlob
        if (blob.isBlank()) return null
        return runCatching { decryptToken(blob) }.getOrNull()
    }

    suspend fun clearDeviceData(keepDeclined: Boolean = true) {
        update {
            DeviceState(
                consentDecided = keepDeclined,
                consentGranted = false,
                deviceUuid = "",
                encryptedTokenBlob = "",
                lastInboxCheckMillis = 0L,
                messages = emptyList(),
                notifiedMessageIds = emptySet(),
            )
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encryptToken(token: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ct.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ct, 0, packed, 1 + iv.size, ct.size)
        return Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decryptToken(blob: String): String {
        val packed = Base64.decode(blob, Base64.NO_WRAP)
        val ivLen = packed[0].toInt() and 0xFF
        require(ivLen in 12..16 && packed.size > 1 + ivLen) { "Invalid token blob" }
        val iv = packed.copyOfRange(1, 1 + ivLen)
        val ct = packed.copyOfRange(1 + ivLen, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "shiftplan_device_token_key"
    }
}
