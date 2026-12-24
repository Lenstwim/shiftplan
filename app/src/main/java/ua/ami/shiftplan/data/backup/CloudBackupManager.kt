package ua.ami.shiftplan.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.ami.shiftplan.data.prefs.ExtrasStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class CloudBackupEntry(
    val uri: Uri,
    val name: String,
    val lastModifiedMillis: Long,
    val sizeBytes: Long,
    val isEncrypted: Boolean,
)

/**
 * Automated cloud/folder backup built on Android Storage Access Framework (SAF).
 * Works seamlessly with Google Drive, OneDrive, Nextcloud, Dropbox, or local folders
 * without requiring OAuth credentials tied to a single APK signing certificate.
 * Supports optional AES-256-GCM passphrase encryption (.spbak format).
 */
class CloudBackupManager(
    private val context: Context,
    private val backupManager: BackupManager,
    private val extrasStore: ExtrasStore,
) {
    suspend fun configureFolder(treeUri: Uri, label: String) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        extrasStore.update { s ->
            s.copy(
                cloudBackup = s.cloudBackup.copy(
                    enabled = true,
                    folderUri = treeUri.toString(),
                    folderLabel = label.ifBlank { extractFolderLabel(treeUri) },
                )
            )
        }
    }

    suspend fun setPassphrase(passphrase: String) {
        if (passphrase.isEmpty()) {
            extrasStore.update { s ->
                s.copy(
                    cloudBackup = s.cloudBackup.copy(
                        encryptEnabled = false,
                        encryptedPassphraseBlob = "",
                    )
                )
            }
            return
        }
        val wrapped = wrapPassphraseInKeystore(passphrase)
        extrasStore.update { s ->
            s.copy(
                cloudBackup = s.cloudBackup.copy(
                    encryptEnabled = true,
                    encryptedPassphraseBlob = wrapped,
                )
            )
        }
    }

    suspend fun clearFolder() {
        extrasStore.update { s ->
            s.copy(
                cloudBackup = s.cloudBackup.copy(
                    enabled = false,
                    folderUri = "",
                    folderLabel = "",
                )
            )
        }
    }

    suspend fun backupNow(force: Boolean = true): Result<String> = withContext(Dispatchers.IO) {
        val cfg = extrasStore.getState().cloudBackup
        if (!cfg.enabled || cfg.folderUri.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Cloud folder not configured"))
        }
        val now = System.currentTimeMillis()
        if (!force && now - cfg.lastBackupMillis < AUTO_BACKUP_MIN_INTERVAL_MILLIS) {
            return@withContext Result.success(cfg.lastBackupFileName)
        }
        runCatching {
            val treeUri = Uri.parse(cfg.folderUri)
            val rawZip = ByteArrayOutputStream().use { bos ->
                backupManager.exportToOutputStream(bos)
                bos.toByteArray()
            }
            val useEncryption = cfg.encryptEnabled
            val payloadBytes = if (useEncryption) {
                if (cfg.encryptedPassphraseBlob.isBlank()) {
                    error("ENCRYPTED_BACKUP_KEY_UNAVAILABLE")
                }
                val storedPassphrase = unwrapPassphraseFromKeystore(cfg.encryptedPassphraseBlob)
                if (storedPassphrase.isNullOrEmpty()) {
                    error("ENCRYPTED_BACKUP_KEY_UNAVAILABLE")
                }
                encryptBytes(rawZip, storedPassphrase)
            } else {
                rawZip
            }

            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
            val ext = if (useEncryption) "spbak" else "zip"
            val mime = if (useEncryption) "application/octet-stream" else "application/zip"
            val fileName = "${BACKUP_PREFIX}${stamp}.$ext"

            val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
            val createdUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mime,
                fileName,
            ) ?: error("Could not create backup file in selected folder")

            context.contentResolver.openOutputStream(createdUri)?.use { os ->
                os.write(payloadBytes)
                os.flush()
            } ?: error("Could not open backup output stream")

            pruneOldBackups(treeUri, keepCount = MAX_CLOUD_BACKUPS)

            extrasStore.update { s ->
                s.copy(
                    cloudBackup = s.cloudBackup.copy(
                        lastBackupMillis = now,
                        lastBackupFileName = fileName,
                    )
                )
            }
            fileName
        }
    }

    suspend fun listBackups(): Result<List<CloudBackupEntry>> = withContext(Dispatchers.IO) {
        val cfg = extrasStore.getState().cloudBackup
        if (cfg.folderUri.isBlank()) return@withContext Result.success(emptyList())
        runCatching {
            val treeUri = Uri.parse(cfg.folderUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            val list = mutableListOf<CloudBackupEntry>()
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0).orEmpty()
                    val name = c.getString(1).orEmpty()
                    val modified = c.getLong(2)
                    val size = c.getLong(3)
                    val isZip = name.endsWith(".zip", ignoreCase = true)
                    val isEnc = name.endsWith(".spbak", ignoreCase = true)
                    if ((isZip || isEnc) && name.startsWith(BACKUP_PREFIX)) {
                        list += CloudBackupEntry(
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                            name = name,
                            lastModifiedMillis = modified,
                            sizeBytes = size,
                            isEncrypted = isEnc,
                        )
                    }
                }
            }
            list.sortedByDescending { it.lastModifiedMillis }
        }
    }

    suspend fun restoreBackup(entry: CloudBackupEntry, manualPassphrase: String? = null): Result<BackupRestoreSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rawBytes = context.contentResolver.openInputStream(entry.uri)?.use { stream ->
                    readBoundedBytes(stream, MAX_BACKUP_READ_BYTES)
                } ?: error("Cannot read selected backup")
                val zipBytes = if (isEncryptedPayload(rawBytes)) {
                    val pass = manualPassphrase?.takeIf { it.isNotEmpty() } ?: run {
                        val blob = extrasStore.getState().cloudBackup.encryptedPassphraseBlob
                        if (blob.isNotBlank()) unwrapPassphraseFromKeystore(blob) else null
                    } ?: error("PASSWORD_REQUIRED")
                    decryptBytes(rawBytes, pass)
                } else {
                    rawBytes
                }
                backupManager.importFromInputStream(ByteArrayInputStream(zipBytes)).getOrThrow()
            }
        }

    private fun pruneOldBackups(treeUri: Uri, keepCount: Int) {
        runCatching {
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            val found = mutableListOf<Triple<String, String, Long>>()
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0).orEmpty()
                    val name = c.getString(1).orEmpty()
                    val modified = c.getLong(2)
                    if (name.startsWith(BACKUP_PREFIX) &&
                        (name.endsWith(".zip", ignoreCase = true) || name.endsWith(".spbak", ignoreCase = true))
                    ) {
                        found += Triple(docId, name, modified)
                    }
                }
            }
            found.sortedByDescending { it.third }.drop(keepCount).forEach { (docId, _, _) ->
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                DocumentsContract.deleteDocument(context.contentResolver, docUri)
            }
        }
    }

    private fun extractFolderLabel(treeUri: Uri): String {
        val last = treeUri.lastPathSegment.orEmpty()
        return last.substringAfterLast(':').substringAfterLast('/').ifBlank { "Cloud folder" }
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun wrapPassphraseInKeystore(passphrase: String): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(passphrase.toByteArray(Charsets.UTF_8))
        val out = ByteArray(1 + iv.size + ct.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun unwrapPassphraseFromKeystore(blob: String): String? {
        return runCatching {
            val raw = Base64.decode(blob, Base64.NO_WRAP)
            val ivLen = raw[0].toInt() and 0xFF
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val ct = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val BACKUP_PREFIX = "ShiftPlan_cloud_"
        private const val MAX_CLOUD_BACKUPS = 5
        private const val AUTO_BACKUP_MIN_INTERVAL_MILLIS = 30L * 60L * 1000L // max 1 auto-backup per 30 min
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "shiftplan_cloud_backup_pass_key"
        private const val AES_GCM_TRANSFORM = "AES/GCM/NoPadding"

        private val MAGIC = "SPBK1".toByteArray(Charsets.US_ASCII)
        private const val SALT_LEN = 16
        private const val IV_LEN = 12
        private const val PBKDF2_ITERATIONS = 100_000

        fun isEncryptedPayload(bytes: ByteArray): Boolean {
            if (bytes.size < MAGIC.size + SALT_LEN + IV_LEN + 16) return false
            for (i in MAGIC.indices) {
                if (bytes[i] != MAGIC[i]) return false
            }
            return true
        }

        fun encryptBytes(plain: ByteArray, passphrase: String): ByteArray {
            val rng = SecureRandom()
            val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
            val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
            val key = deriveKey(passphrase, salt)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plain)
            val out = ByteArray(MAGIC.size + SALT_LEN + IV_LEN + encrypted.size)
            var offset = 0
            System.arraycopy(MAGIC, 0, out, offset, MAGIC.size); offset += MAGIC.size
            System.arraycopy(salt, 0, out, offset, SALT_LEN); offset += SALT_LEN
            System.arraycopy(iv, 0, out, offset, IV_LEN); offset += IV_LEN
            System.arraycopy(encrypted, 0, out, offset, encrypted.size)
            return out
        }

        fun decryptBytes(payload: ByteArray, passphrase: String): ByteArray {
            require(isEncryptedPayload(payload)) { "Invalid encrypted backup header" }
            val saltStart = MAGIC.size
            val ivStart = saltStart + SALT_LEN
            val ctStart = ivStart + IV_LEN
            val salt = payload.copyOfRange(saltStart, ivStart)
            val iv = payload.copyOfRange(ivStart, ctStart)
            val ct = payload.copyOfRange(ctStart, payload.size)
            val key = deriveKey(passphrase, salt)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(ct)
        }

        private const val MAX_BACKUP_READ_BYTES = 128 * 1024 * 1024

        private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n == -1) break
                total += n
                if (total > maxBytes) error("Backup exceeds safety limit")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
            val chars = passphrase.toCharArray()
            val spec = PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, 256)
            return try {
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                val encoded = factory.generateSecret(spec).encoded
                try {
                    SecretKeySpec(encoded, "AES")
                } finally {
                    encoded.fill(0)
                }
            } finally {
                spec.clearPassword()
                chars.fill('\u0000')
            }
        }
    }
}
