package ua.ami.shiftplan.data.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import ua.ami.shiftplan.BuildConfig
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.backup.BackupManager
import ua.ami.shiftplan.data.db.AppDatabase
import ua.ami.shiftplan.data.device.DeviceStore
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.domain.HolidayCalculator
import ua.ami.shiftplan.domain.HolidayCategory
import ua.ami.shiftplan.domain.HolidayItem
import ua.ami.shiftplan.platform.UpdateNotifier
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale

class UpdateManager(
    private val context: Context,
    private val updateStore: UpdateStore,
    private val settingsStore: SettingsStore,
    private val backupManager: BackupManager? = null,
    private val deviceStore: DeviceStore? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    private val _contentNotice = MutableStateFlow<String?>(null)
    val contentNotice: StateFlow<String?> = _contentNotice.asStateFlow()

    private val _announcementBanner = MutableStateFlow<String?>(null)
    val announcementBanner: StateFlow<String?> = _announcementBanner.asStateFlow()

    val prefsFlow: Flow<UpdatePrefsState> get() = updateStore.stateFlow

    private var activeJob: Job? = null

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    /**
     * Loads previously cached content.json so remote holidays and announcements work offline on every launch.
     */
    suspend fun loadCachedContent() = withContext(Dispatchers.IO) {
        val state = updateStore.getState()
        if (state.cachedContentJson.isNotBlank()) {
            runCatching {
                val payload = json.decodeFromString<RemoteContentPayload>(state.cachedContentJson)
                applyRemoteHolidays(payload)
                _announcementBanner.value = payload.localizedAnnouncement(Locale.getDefault().language)
            }
        }
    }

    /**
     * Runs once after an app version upgrade to verify SQLite calendar integrity non-destructively.
     * Never wipes or alters user records.
     */
    suspend fun runPostUpdateSafetyCheck(database: AppDatabase) = withContext(Dispatchers.IO) {
        val prefs = updateStore.getState()
        val currentCode = BuildConfig.VERSION_CODE
        if (prefs.lastRunVersionCode == currentCode) return@withContext
        val ok = AppDatabase.verifyIntegrity(database)
        if (!ok) {
            _contentNotice.value = context.getString(R.string.update_integrity_warning)
        }
        updateStore.setLastRunVersionCode(currentCode)
        updateStore.setSnoozedUntil(0L)
        UpdateNotifier.cancelSnoozeRecheck(context)
    }

    fun cleanupOldUpdates() {
        scope.launch {
            runCatching {
                updatesDir.listFiles()?.forEach { f ->
                    if (f.isFile) f.delete()
                }
            }
        }
    }

    fun consumeContentNotice() {
        _contentNotice.value = null
    }

    fun dismissDialog() {
        activeJob?.cancel()
        activeJob = null
        _uiState.value = UpdateUiState.Idle
    }

    fun snooze(
        versionCode: Int,
        durationMillis: Long = UpdateSnoozeOptions.DEFAULT_DURATION_MILLIS,
    ): Long {
        val clamped = UpdateSnoozeOptions.clamp(durationMillis)
        val until = System.currentTimeMillis() + clamped
        scope.launch {
            updateStore.setSnoozedUntil(until)
        }
        UpdateNotifier.scheduleSnoozeRecheck(context, clamped)
        _uiState.value = UpdateUiState.Idle
        return clamped
    }

    fun clearSnooze() {
        scope.launch {
            updateStore.setSnoozedUntil(0L)
        }
        UpdateNotifier.cancelSnoozeRecheck(context)
    }

    fun skipVersion(versionCode: Int) {
        scope.launch {
            updateStore.setSkippedVersion(versionCode)
            updateStore.setSnoozedUntil(0L)
        }
        UpdateNotifier.cancelSnoozeRecheck(context)
        _uiState.value = UpdateUiState.Idle
    }

    private class SecurityUpdateException(val kind: UpdateErrorKind, message: String = "") : Exception(message)

    suspend fun getOrCreateLocalDeviceId(): String = withContext(Dispatchers.IO) {
        updateStore.getOrCreateLocalDeviceId()
    }

    suspend fun getTargetingDeviceIds(): List<String> = withContext(Dispatchers.IO) {
        val ids = mutableListOf<String>()
        deviceStore?.getState()?.deviceUuid?.trim()?.takeIf { it.isNotEmpty() }?.let { ids.add(it) }
        val localId = updateStore.getOrCreateLocalDeviceId().trim()
        if (localId.isNotEmpty() && ids.none { it.equals(localId, ignoreCase = true) }) {
            ids.add(localId)
        }
        ids
    }

    private suspend fun fetchAndVerifyManifest(prefs: UpdatePrefsState): Pair<UpdateManifest, Boolean> {
        if (!UpdateTrust.isPublicKeyConfigured()) {
            throw SecurityUpdateException(UpdateErrorKind.KEY_NOT_CONFIGURED)
        }
        val manifestBytes = downloadBytes(UpdateTrust.OFFICIAL_MANIFEST_URL, MAX_MANIFEST_BYTES)
        val sigBytes = downloadBytes(UpdateTrust.OFFICIAL_MANIFEST_SIG_URL, MAX_SIGNATURE_BYTES)
        val sigBase64 = sigBytes.toString(Charsets.UTF_8).trim()
        if (!UpdateTrust.verifySignature(manifestBytes, sigBase64)) {
            throw SecurityUpdateException(UpdateErrorKind.UNTRUSTED_SIGNATURE)
        }
        val manifest = json.decodeFromString<UpdateManifest>(manifestBytes.toString(Charsets.UTF_8))
        if (manifest.latestVersionCode < prefs.maxSeenManifestVersion) {
            throw SecurityUpdateException(UpdateErrorKind.ROLLBACK_BLOCKED)
        }
        if (!UpdateTrust.isAllowedOfficialUrl(manifest.fullApkUrl)) {
            throw SecurityUpdateException(UpdateErrorKind.HOST_BLOCKED)
        }
        if (manifest.fullApkSha256.length != 64) {
            throw SecurityUpdateException(UpdateErrorKind.INVALID_MANIFEST)
        }
        val isTargeted = UpdatePlanner.isManifestTargetedToDevice(manifest, getTargetingDeviceIds())
        if (isTargeted) {
            updateStore.recordSeenManifestVersion(manifest.latestVersionCode)
        }
        return manifest to isTargeted
    }

    fun checkForUpdates(isManual: Boolean) {
        if (activeJob?.isActive == true) return
        activeJob = scope.launch {
            val prefs = updateStore.getState()
            val now = System.currentTimeMillis()
            if (!isManual && now - prefs.lastCheckedAtMillis < AUTO_CHECK_INTERVAL_MILLIS) {
                return@launch
            }
            if (isManual) {
                _uiState.value = UpdateUiState.Checking
            }

            try {
                val (manifest, isTargeted) = fetchAndVerifyManifest(prefs)
                updateStore.setLastChecked(now)

                // If this release is targeted strictly to other device UUID(s), pretend no update exists here
                if (!isTargeted) {
                    if (isManual) _uiState.value = UpdateUiState.UpToDate
                    return@launch
                }

                // Layer 1: Silent remote reference data update (signed holidays / default rates / notice)
                manifest.content?.let { contentDesc ->
                    maybeUpdateContent(contentDesc, prefs.appliedContentVersion)
                }

                // Layer 2: Signed binary APK delta update (or signed full APK)
                val installedCode = BuildConfig.VERSION_CODE
                if (manifest.latestVersionCode <= installedCode) {
                    if (isManual) _uiState.value = UpdateUiState.UpToDate
                    return@launch
                }

                val isMandatory = installedCode < manifest.minSupportedVersionCode
                if (!isManual && !isMandatory) {
                    if (prefs.skippedVersionCode == manifest.latestVersionCode) return@launch
                    if (now < prefs.snoozedUntilMillis) return@launch
                }

                val selection = UpdatePlanner.chooseDownload(manifest, installedCode)
                _uiState.value = UpdateUiState.Available(
                    manifest = manifest,
                    selection = selection,
                    isMandatory = isMandatory,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SecurityUpdateException) {
                if (isManual) _uiState.value = UpdateUiState.Error(se.kind, se.message.orEmpty())
            } catch (e: kotlinx.serialization.SerializationException) {
                if (isManual) _uiState.value = UpdateUiState.Error(UpdateErrorKind.INVALID_MANIFEST, e.message.orEmpty())
            } catch (e: Exception) {
                if (isManual) _uiState.value = UpdateUiState.Error(UpdateErrorKind.NETWORK, e.message.orEmpty())
            }
        }
    }

    /**
     * Silent background check invoked daily by AlarmManager.
     * Shows a system notification if a newer version is available so tapping it opens the popup.
     */
    suspend fun checkForUpdatesInBackground(): Boolean = withContext(Dispatchers.IO) {
        val prefs = updateStore.getState()
        try {
            val (manifest, isTargeted) = fetchAndVerifyManifest(prefs)
            val now = System.currentTimeMillis()
            updateStore.setLastChecked(now)

            if (!isTargeted) return@withContext false

            manifest.content?.let { contentDesc ->
                maybeUpdateContent(contentDesc, prefs.appliedContentVersion)
            }

            val installedCode = BuildConfig.VERSION_CODE
            if (manifest.latestVersionCode <= installedCode) return@withContext false

            val isMandatory = installedCode < manifest.minSupportedVersionCode
            if (!isMandatory) {
                if (prefs.skippedVersionCode == manifest.latestVersionCode) return@withContext false
                if (now < prefs.snoozedUntilMillis) return@withContext false
            }

            val selection = UpdatePlanner.chooseDownload(manifest, installedCode)
            val patchSize = (selection as? UpdateSelection.Patch)?.sizeBytes
            UpdateNotifier.showUpdateAvailableNotification(
                context = context,
                versionCode = manifest.latestVersionCode,
                versionName = manifest.latestVersionName,
                patchSizeBytes = patchSize,
                fullSizeBytes = manifest.fullApkSizeBytes,
                isPreview = false,
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Displays a safe local preview of the UpdateHostDialog (never downloads or installs anything).
     */
    fun showPreviewUpdate(
        versionCode: Int = BuildConfig.VERSION_CODE + 1,
        versionName: String = UpdateNotifier.defaultPreviewVersionName(),
        patchSizeBytes: Long = UpdateNotifier.DEFAULT_PREVIEW_PATCH_BYTES,
        fullSizeBytes: Long = UpdateNotifier.DEFAULT_PREVIEW_FULL_BYTES,
        customNotes: String = "",
    ) {
        val notesList = customNotes.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty {
                listOf(
                    "Мгновенное обновление патчем без полной перекачки APK",
                    "Автоматическая резервная копия календаря перед установкой",
                    "Проверка подписи и защита от отката версии",
                )
            }
        val dummySha = "0".repeat(64)
        val patchDesc = PatchDescriptor(
            fromVersionCode = BuildConfig.VERSION_CODE,
            url = "https://github.com/Lenstwim/shiftplan/releases/latest",
            sizeBytes = patchSizeBytes.coerceAtLeast(1L),
            sha256 = dummySha,
        )
        val manifest = UpdateManifest(
            latestVersionCode = maxOf(versionCode, BuildConfig.VERSION_CODE + 1),
            latestVersionName = versionName.ifBlank { UpdateNotifier.defaultPreviewVersionName() },
            changelog = mapOf(
                "ru" to notesList,
                "uk" to notesList,
                "en" to notesList,
            ),
            fullApkUrl = "https://github.com/Lenstwim/shiftplan/releases/latest",
            fullApkSizeBytes = fullSizeBytes.coerceAtLeast(patchSizeBytes + 1L),
            fullApkSha256 = dummySha,
            patches = listOf(patchDesc),
        )
        _uiState.value = UpdateUiState.Available(
            manifest = manifest,
            selection = UpdateSelection.Patch(patchDesc),
            isMandatory = false,
            isPreview = true,
        )
    }

    fun startUpdate(manifest: UpdateManifest, forceFullApk: Boolean = false) {
        activeJob?.cancel()
        activeJob = scope.launch {
            val selection: UpdateSelection = if (forceFullApk) {
                UpdateSelection.FullApk(
                    url = manifest.fullApkUrl,
                    sizeBytes = manifest.fullApkSizeBytes,
                    sha256 = manifest.fullApkSha256,
                )
            } else {
                UpdatePlanner.chooseDownload(manifest, BuildConfig.VERSION_CODE)
            }

            if (!UpdateTrust.isAllowedOfficialUrl(selection.url)) {
                _uiState.value = UpdateUiState.Error(UpdateErrorKind.HOST_BLOCKED)
                return@launch
            }
            if (!UpdateTrust.isPublicKeyConfigured()) {
                _uiState.value = UpdateUiState.Error(UpdateErrorKind.KEY_NOT_CONFIGURED)
                return@launch
            }
            if (manifest.latestVersionCode <= BuildConfig.VERSION_CODE) {
                _uiState.value = UpdateUiState.Error(UpdateErrorKind.ROLLBACK_BLOCKED)
                return@launch
            }
            if (!UpdatePlanner.isManifestTargetedToDevice(manifest, getTargetingDeviceIds())) {
                _uiState.value = UpdateUiState.Error(UpdateErrorKind.NOT_TARGETED)
                return@launch
            }

            val dir = updatesDir
            val downloadedFile = File(
                dir,
                if (selection is UpdateSelection.Patch) "update_${manifest.latestVersionCode}.patch"
                else "ShiftPlan_${manifest.latestVersionCode}.apk",
            )
            val targetApk = File(dir, "ShiftPlan_${manifest.latestVersionCode}.apk")

            try {
                _uiState.value = UpdateUiState.Downloading(
                    manifest = manifest,
                    selection = selection,
                    downloadedBytes = 0L,
                    totalBytes = selection.sizeBytes,
                )

                downloadToFile(selection.url, downloadedFile) { downloaded, total ->
                    _uiState.value = UpdateUiState.Downloading(
                        manifest = manifest,
                        selection = selection,
                        downloadedBytes = downloaded,
                        totalBytes = if (total > 0L) total else selection.sizeBytes,
                    )
                }

                // Mandatory SHA-256 verification for both patch and full APK
                val downloadedHash = DeltaPatcher.sha256Hex(downloadedFile)
                if (selection.sha256.length != 64 ||
                    !downloadedHash.equals(selection.sha256, ignoreCase = true)
                ) {
                    downloadedFile.delete()
                    _uiState.value = UpdateUiState.Error(UpdateErrorKind.HASH_MISMATCH)
                    return@launch
                }

                // Verify ECDSA P-256 author signature on patch before executing DeltaPatcher
                if (selection is UpdateSelection.Patch) {
                    val patchSig = selection.descriptor.signature.ifBlank {
                        runCatching {
                            downloadBytes("${selection.url}.sig", MAX_SIGNATURE_BYTES)
                                .toString(Charsets.UTF_8).trim()
                        }.getOrDefault("")
                    }
                    if (!UpdateTrust.verifyFileSignature(downloadedFile, patchSig)) {
                        downloadedFile.delete()
                        _uiState.value = UpdateUiState.Error(UpdateErrorKind.UNTRUSTED_SIGNATURE)
                        return@launch
                    }
                }

                // If patch, reconstruct full APK from currently installed APK
                val readyApk = if (selection is UpdateSelection.Patch) {
                    _uiState.value = UpdateUiState.Applying(manifest, 0f)
                    val installedApk = File(context.applicationInfo.sourceDir)
                    val tempOut = File(dir, "ShiftPlan_${manifest.latestVersionCode}.apk.tmp")
                    try {
                        DeltaPatcher.applyPatch(
                            oldFile = installedApk,
                            patchFile = downloadedFile,
                            outputFile = tempOut,
                            expectedManifestSha256Hex = manifest.fullApkSha256,
                            onProgress = { progress ->
                                _uiState.value = UpdateUiState.Applying(manifest, progress)
                            },
                        )
                        downloadedFile.delete()
                        if (targetApk.exists()) targetApk.delete()
                        if (!tempOut.renameTo(targetApk)) {
                            tempOut.copyTo(targetApk, overwrite = true)
                            tempOut.delete()
                        }
                        targetApk
                    } catch (e: Exception) {
                        downloadedFile.delete()
                        tempOut.delete()
                        _uiState.value = UpdateUiState.FallbackOffer(
                            manifest = manifest,
                            message = context.getString(R.string.update_patch_apply_error),
                        )
                        return@launch
                    }
                } else {
                    downloadedFile
                }

                // Verify APK package name, anti-downgrade, and matching release signature
                val apkCheckError = verifyCandidateApk(readyApk)
                if (apkCheckError != null) {
                    readyApk.delete()
                    _uiState.value = UpdateUiState.Error(apkCheckError)
                    return@launch
                }

                // Save an automatic safety snapshot of the user's calendar before launching installer
                backupManager?.saveAutoBackupBeforeImport(
                    "pre_update_v${BuildConfig.VERSION_CODE}_to_v${manifest.latestVersionCode}"
                )?.onSuccess {
                    _contentNotice.value = context.getString(R.string.update_backup_created)
                }

                val needsPerm = !context.packageManager.canRequestPackageInstalls()
                _uiState.value = UpdateUiState.ReadyToInstall(
                    manifest = manifest,
                    apkFile = readyApk,
                    needsUnknownSourcesPermission = needsPerm,
                )
            } catch (ce: CancellationException) {
                downloadedFile.delete()
                throw ce
            } catch (e: Exception) {
                downloadedFile.delete()
                if (selection is UpdateSelection.Patch) {
                    _uiState.value = UpdateUiState.FallbackOffer(
                        manifest = manifest,
                        message = context.getString(R.string.update_patch_download_error),
                    )
                } else {
                    _uiState.value = UpdateUiState.Error(UpdateErrorKind.NETWORK, e.message.orEmpty())
                }
            }
        }
    }

    fun refreshInstallPermissionState() {
        val current = _uiState.value
        if (current is UpdateUiState.ReadyToInstall) {
            val needsPerm = !context.packageManager.canRequestPackageInstalls()
            _uiState.value = current.copy(needsUnknownSourcesPermission = needsPerm)
        }
    }

    fun openInstallPermissionSettings(hostContext: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${hostContext.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { hostContext.startActivity(intent) }
    }

    fun launchInstaller(hostContext: Context, apkFile: File): Boolean {
        if (!apkFile.exists()) {
            _uiState.value = UpdateUiState.Error(UpdateErrorKind.INSTALL_FAILED)
            return false
        }
        if (!hostContext.packageManager.canRequestPackageInstalls()) {
            refreshInstallPermissionState()
            openInstallPermissionSettings(hostContext)
            return false
        }
        val apkCheckError = verifyCandidateApk(apkFile)
        if (apkCheckError != null) {
            _uiState.value = UpdateUiState.Error(apkCheckError)
            return false
        }
        return try {
            val uri = FileProvider.getUriForFile(
                hostContext,
                "${hostContext.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            hostContext.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            _uiState.value = UpdateUiState.Error(UpdateErrorKind.INSTALL_FAILED)
            false
        } catch (_: SecurityException) {
            _uiState.value = UpdateUiState.Error(UpdateErrorKind.INSTALL_FAILED)
            false
        }
    }

    /**
     * Guards user calendar data by rejecting APKs with a different package name,
     * older versionCode (downgrade), or mismatched signing certificate.
     */
    @Suppress("DEPRECATION")
    internal fun verifyCandidateApk(apkFile: File): UpdateErrorKind? {
        return runCatching {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
                ?: return UpdateErrorKind.INSTALL_FAILED
            if (archiveInfo.packageName != context.packageName) {
                return UpdateErrorKind.SIGNATURE_MISMATCH
            }
            val installedInfo = pm.getPackageInfo(context.packageName, flags)
            val archiveVersion = versionCodeOf(archiveInfo)
            val installedVersion = versionCodeOf(installedInfo)
            if (archiveVersion <= installedVersion) {
                return UpdateErrorKind.DOWNGRADE_BLOCKED
            }
            val installedCerts = signingCertHashes(installedInfo)
            val archiveCerts = signingCertHashes(archiveInfo)
            if (installedCerts.isEmpty() || archiveCerts.isEmpty() || (installedCerts intersect archiveCerts).isEmpty()) {
                return UpdateErrorKind.SIGNATURE_MISMATCH
            }
            null
        }.getOrElse { UpdateErrorKind.SIGNATURE_MISMATCH }
    }

    @Suppress("DEPRECATION")
    private fun versionCodeOf(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun signingCertHashes(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()
        return signatures.map { DeltaPatcher.sha256Hex(it.toByteArray()) }.toSet()
    }

    private suspend fun maybeUpdateContent(descriptor: ContentDescriptor, currentVersion: Int) {
        if (descriptor.version <= currentVersion) return
        if (!UpdateTrust.isAllowedOfficialUrl(descriptor.url)) return
        if (!UpdateTrust.isPublicKeyConfigured()) return
        runCatching {
            val contentBytes = downloadBytes(descriptor.url, MAX_CONTENT_BYTES)
            val contentSig = descriptor.signature.ifBlank {
                downloadBytes("${descriptor.url}.sig", MAX_SIGNATURE_BYTES)
                    .toString(Charsets.UTF_8).trim()
            }
            if (!UpdateTrust.verifySignature(contentBytes, contentSig)) {
                return
            }
            val actualHash = DeltaPatcher.sha256Hex(contentBytes)
            if (descriptor.sha256.length != 64 ||
                !actualHash.equals(descriptor.sha256, ignoreCase = true)
            ) {
                return
            }
            val contentJson = contentBytes.toString(Charsets.UTF_8)
            val payload = json.decodeFromString<RemoteContentPayload>(contentJson)
            if (payload.version != descriptor.version || payload.version <= currentVersion) {
                return
            }
            updateStore.saveContentCache(payload.version, contentJson)
            applyRemoteHolidays(payload)
            applyRemoteDefaultRates(payload)
            val announcement = payload.localizedAnnouncement(Locale.getDefault().language)
            _announcementBanner.value = announcement
            _contentNotice.value = announcement ?: context.getString(R.string.update_content_updated)
        }
    }

    private fun applyRemoteHolidays(payload: RemoteContentPayload) {
        val items = payload.extraHolidays.mapNotNull { entry ->
            val date = runCatching { LocalDate.parse(entry.date) }.getOrNull() ?: return@mapNotNull null
            val category = runCatching {
                HolidayCategory.valueOf(entry.category.uppercase(Locale.ROOT))
            }.getOrDefault(HolidayCategory.CZECH)
            val title = entry.localizedTitle()
            if (title.isBlank()) return@mapNotNull null
            HolidayItem(
                date = date,
                nameRes = R.string.cd_holiday_indicator,
                category = category,
                customTitle = title,
            )
        }
        HolidayCalculator.setRemoteHolidays(items)
    }

    private suspend fun applyRemoteDefaultRates(payload: RemoteContentPayload) {
        val rates = payload.defaultRates ?: return
        val cur = settingsStore.getSettings()
        if (cur.ratesLockedManually) return
        // Apply updated offline default rates only if user hasn't fetched newer live rates
        if (cur.ratesUpdatedAt.isNotBlank() && rates.updatedAt.isNotBlank() && cur.ratesUpdatedAt >= rates.updatedAt) {
            return
        }
        settingsStore.update { s ->
            s.copy(
                rateUah = rates.uah ?: s.rateUah,
                rateUsd = rates.usd ?: s.rateUsd,
                rateEur = rates.eur ?: s.rateEur,
                ratePln = rates.pln ?: s.ratePln,
                ratesUpdatedAt = rates.updatedAt.ifBlank { s.ratesUpdatedAt },
            )
        }
    }

    private fun downloadBytes(rawUrl: String, maxBytes: Int): ByteArray {
        val conn = openHttpsConnectionWithRedirects(rawUrl)
        return try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            conn.inputStream.use { input ->
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) error("Response too large")
                    out.write(buf, 0, read)
                }
            }
            out.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadToFile(
        rawUrl: String,
        dest: File,
        onProgress: (Long, Long) -> Unit,
    ) {
        dest.parentFile?.mkdirs()
        val conn = openHttpsConnectionWithRedirects(rawUrl)
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            val total = conn.contentLengthLong
            val buf = ByteArray(32 * 1024)
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        downloaded += read
                        if (downloaded > MAX_DOWNLOAD_BYTES) error("Download exceeds safety limit")
                        output.write(buf, 0, read)
                        onProgress(downloaded, total)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttpsConnectionWithRedirects(startUrl: String, maxRedirects: Int = 5): HttpURLConnection {
        var currentUrl = startUrl
        repeat(maxRedirects + 1) {
            if (!UpdateTrust.isAllowedOfficialUrl(currentUrl)) {
                throw SecurityUpdateException(UpdateErrorKind.HOST_BLOCKED, "Disallowed host")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "ShiftPlan/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) error("Redirect without Location")
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        error("Too many redirects")
    }

    companion object {
        private const val AUTO_CHECK_INTERVAL_MILLIS = 60L * 1000L // 1 minute cooldown between auto-checks
        private const val MAX_MANIFEST_BYTES = 256 * 1024
        private const val MAX_CONTENT_BYTES = 512 * 1024
        private const val MAX_SIGNATURE_BYTES = 4096
        private const val MAX_DOWNLOAD_BYTES = 200L * 1024L * 1024L
    }
}
