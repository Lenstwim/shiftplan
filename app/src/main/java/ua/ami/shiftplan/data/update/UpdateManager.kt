package ua.ami.shiftplan.data.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import ua.ami.shiftplan.BuildConfig
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.domain.HolidayCalculator
import ua.ami.shiftplan.domain.HolidayCategory
import ua.ami.shiftplan.domain.HolidayItem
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
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    private val _contentNotice = MutableStateFlow<String?>(null)
    val contentNotice: StateFlow<String?> = _contentNotice.asStateFlow()

    private var activeJob: Job? = null

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    /**
     * Loads previously cached content.json so remote holidays work offline on every launch.
     */
    suspend fun loadCachedContent() = withContext(Dispatchers.IO) {
        val state = updateStore.getState()
        if (state.cachedContentJson.isNotBlank()) {
            runCatching {
                val payload = json.decodeFromString<RemoteContentPayload>(state.cachedContentJson)
                applyRemoteHolidays(payload)
            }
        }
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

    fun snooze(versionCode: Int) {
        scope.launch {
            updateStore.setSnoozedUntil(System.currentTimeMillis() + SNOOZE_INTERVAL_MILLIS)
        }
        _uiState.value = UpdateUiState.Idle
    }

    fun skipVersion(versionCode: Int) {
        scope.launch {
            updateStore.setSkippedVersion(versionCode)
        }
        _uiState.value = UpdateUiState.Idle
    }

    fun checkForUpdates(isManual: Boolean) {
        if (activeJob?.isActive == true) return
        activeJob = scope.launch {
            val prefs = updateStore.getState()
            val manifestUrl = prefs.manifestUrl.trim()

            if (manifestUrl.isBlank()) {
                if (isManual) _uiState.value = UpdateUiState.Error(UpdateErrorKind.NOT_CONFIGURED)
                return@launch
            }
            if (!UpdatePlanner.isAllowedHttpsUrl(manifestUrl)) {
                if (isManual) _uiState.value = UpdateUiState.Error(UpdateErrorKind.INSECURE_URL)
                return@launch
            }

            val now = System.currentTimeMillis()
            if (!isManual && now - prefs.lastCheckedAtMillis < AUTO_CHECK_INTERVAL_MILLIS) {
                return@launch
            }

            if (isManual) {
                _uiState.value = UpdateUiState.Checking
            }

            try {
                val rawJson = downloadText(manifestUrl, MAX_MANIFEST_BYTES)
                val manifest = json.decodeFromString<UpdateManifest>(rawJson)
                updateStore.setLastChecked(now)

                // Layer 1: Silent remote reference data update (holidays / default rates / notice)
                manifest.content?.let { contentDesc ->
                    maybeUpdateContent(contentDesc, prefs.appliedContentVersion)
                }

                // Layer 2: Binary APK delta update (or full APK fallback)
                val installedCode = BuildConfig.VERSION_CODE
                if (manifest.latestVersionCode <= installedCode) {
                    if (isManual) _uiState.value = UpdateUiState.UpToDate
                    return@launch
                }

                if (!UpdatePlanner.isAllowedHttpsUrl(manifest.fullApkUrl)) {
                    if (isManual) _uiState.value = UpdateUiState.Error(UpdateErrorKind.INVALID_MANIFEST)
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
            } catch (e: kotlinx.serialization.SerializationException) {
                if (isManual) _uiState.value = UpdateUiState.Error(UpdateErrorKind.INVALID_MANIFEST, e.message.orEmpty())
            } catch (e: Exception) {
                if (isManual) _uiState.value = UpdateUiState.Error(UpdateErrorKind.NETWORK, e.message.orEmpty())
            }
        }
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

            if (!UpdatePlanner.isAllowedHttpsUrl(selection.url)) {
                _uiState.value = UpdateUiState.Error(UpdateErrorKind.INSECURE_URL)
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

                // Verify downloaded file SHA-256
                val downloadedHash = DeltaPatcher.sha256Hex(downloadedFile)
                if (selection.sha256.length == 64 &&
                    !downloadedHash.equals(selection.sha256, ignoreCase = true)
                ) {
                    downloadedFile.delete()
                    if (selection is UpdateSelection.Patch) {
                        _uiState.value = UpdateUiState.FallbackOffer(
                            manifest = manifest,
                            message = context.getString(R.string.update_patch_hash_error),
                        )
                    } else {
                        _uiState.value = UpdateUiState.Error(UpdateErrorKind.HASH_MISMATCH)
                    }
                    return@launch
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

    private suspend fun maybeUpdateContent(descriptor: ContentDescriptor, currentVersion: Int) {
        if (descriptor.version <= currentVersion) return
        if (!UpdatePlanner.isAllowedHttpsUrl(descriptor.url)) return
        runCatching {
            val contentJson = downloadText(descriptor.url, MAX_CONTENT_BYTES)
            val actualHash = DeltaPatcher.sha256Hex(contentJson.toByteArray(Charsets.UTF_8))
            if (descriptor.sha256.length == 64 &&
                !actualHash.equals(descriptor.sha256, ignoreCase = true)
            ) {
                return
            }
            val payload = json.decodeFromString<RemoteContentPayload>(contentJson)
            updateStore.saveContentCache(payload.version, contentJson)
            applyRemoteHolidays(payload)
            applyRemoteDefaultRates(payload)
            val notice = payload.localizedAnnouncement(Locale.getDefault().language)
                ?: context.getString(R.string.update_content_updated)
            _contentNotice.value = notice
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

    private fun downloadText(rawUrl: String, maxBytes: Int): String {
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
            out.toString(Charsets.UTF_8.name())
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
            if (!UpdatePlanner.isAllowedHttpsUrl(currentUrl)) {
                error("Only HTTPS URLs are allowed")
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
        private const val AUTO_CHECK_INTERVAL_MILLIS = 24L * 60L * 60L * 1000L // 24 hours
        private const val SNOOZE_INTERVAL_MILLIS = 24L * 60L * 60L * 1000L // 24 hours
        private const val MAX_MANIFEST_BYTES = 256 * 1024
        private const val MAX_CONTENT_BYTES = 512 * 1024
        private const val MAX_DOWNLOAD_BYTES = 200L * 1024L * 1024L
    }
}
