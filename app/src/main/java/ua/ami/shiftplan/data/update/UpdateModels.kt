package ua.ami.shiftplan.data.update

import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale

@Serializable
data class PatchDescriptor(
    val fromVersionCode: Int,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val signature: String = "",
)

@Serializable
data class ContentDescriptor(
    val version: Int,
    val url: String,
    val sha256: String,
    val signature: String = "",
)

@Serializable
data class UpdateManifest(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val minSupportedVersionCode: Int = 1,
    val changelog: Map<String, List<String>> = emptyMap(),
    val fullApkUrl: String,
    val fullApkSizeBytes: Long,
    val fullApkSha256: String,
    val patches: List<PatchDescriptor> = emptyList(),
    val content: ContentDescriptor? = null,
    val targetDeviceUuids: List<String> = emptyList(),
) {
    fun localizedChangelog(languageCode: String = Locale.getDefault().language): List<String> {
        val code = languageCode.lowercase(Locale.ROOT)
        return changelog[code]
            ?: changelog["uk"]
            ?: changelog["ru"]
            ?: changelog["en"]
            ?: changelog.values.firstOrNull()
            ?: emptyList()
    }
}

@Serializable
data class RemoteDefaultRates(
    val uah: Double? = null,
    val usd: Double? = null,
    val eur: Double? = null,
    val pln: Double? = null,
    val updatedAt: String = "",
)

@Serializable
data class RemoteHolidayEntry(
    val date: String, // ISO YYYY-MM-DD
    val title: Map<String, String> = emptyMap(),
    val category: String = "CZECH", // CZECH, UKRAINIAN, CHURCH
) {
    fun localizedTitle(languageCode: String = Locale.getDefault().language): String {
        val code = languageCode.lowercase(Locale.ROOT)
        return title[code]
            ?: title["uk"]
            ?: title["ru"]
            ?: title["en"]
            ?: title.values.firstOrNull()
            ?: ""
    }
}

@Serializable
data class RemoteContentPayload(
    val version: Int,
    val defaultRates: RemoteDefaultRates? = null,
    val extraHolidays: List<RemoteHolidayEntry> = emptyList(),
    val announcement: Map<String, String> = emptyMap(),
) {
    fun localizedAnnouncement(languageCode: String = Locale.getDefault().language): String? {
        val code = languageCode.lowercase(Locale.ROOT)
        return (announcement[code]
            ?: announcement["uk"]
            ?: announcement["ru"]
            ?: announcement["en"]
            ?: announcement.values.firstOrNull())
            ?.takeIf { it.isNotBlank() }
    }
}

sealed interface UpdateSelection {
    val url: String
    val sizeBytes: Long
    val sha256: String

    data class Patch(val descriptor: PatchDescriptor) : UpdateSelection {
        override val url: String get() = descriptor.url
        override val sizeBytes: Long get() = descriptor.sizeBytes
        override val sha256: String get() = descriptor.sha256
    }

    data class FullApk(
        override val url: String,
        override val sizeBytes: Long,
        override val sha256: String,
    ) : UpdateSelection
}

enum class UpdateErrorKind {
    NETWORK,
    INVALID_MANIFEST,
    INSECURE_URL,
    NOT_CONFIGURED,
    HASH_MISMATCH,
    INSTALL_FAILED,
    SIGNATURE_MISMATCH,
    DOWNGRADE_BLOCKED,
    UNTRUSTED_SIGNATURE,
    KEY_NOT_CONFIGURED,
    ROLLBACK_BLOCKED,
    HOST_BLOCKED,
    NOT_TARGETED,
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState

    data class Available(
        val manifest: UpdateManifest,
        val selection: UpdateSelection,
        val isMandatory: Boolean,
        val isPreview: Boolean = false,
    ) : UpdateUiState

    data class Downloading(
        val manifest: UpdateManifest,
        val selection: UpdateSelection,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : UpdateUiState

    data class Applying(
        val manifest: UpdateManifest,
        val progress: Float,
    ) : UpdateUiState

    data class ReadyToInstall(
        val manifest: UpdateManifest,
        val apkFile: File,
        val needsUnknownSourcesPermission: Boolean,
    ) : UpdateUiState

    data class FallbackOffer(
        val manifest: UpdateManifest,
        val message: String,
    ) : UpdateUiState

    data class Error(
        val kind: UpdateErrorKind,
        val detail: String = "",
    ) : UpdateUiState
}

object UpdatePlanner {
    private const val MAX_USEFUL_PATCH_RATIO = 0.70

    /**
     * Chooses binary delta patch only when one exists for the installed versionCode,
     * has valid HTTPS URL + SHA-256, and is meaningfully smaller than the full APK (< 70%).
     */
    fun chooseDownload(manifest: UpdateManifest, installedVersionCode: Int): UpdateSelection {
        val full = UpdateSelection.FullApk(
            url = manifest.fullApkUrl,
            sizeBytes = manifest.fullApkSizeBytes,
            sha256 = manifest.fullApkSha256,
        )
        val candidate = manifest.patches.firstOrNull { p ->
            p.fromVersionCode == installedVersionCode &&
                UpdateTrust.isAllowedOfficialUrl(p.url) &&
                p.sha256.length == 64 &&
                p.sizeBytes > 0L
        } ?: return full

        val worthwhile = manifest.fullApkSizeBytes <= 0L ||
            candidate.sizeBytes < (manifest.fullApkSizeBytes * MAX_USEFUL_PATCH_RATIO)

        return if (worthwhile) UpdateSelection.Patch(candidate) else full
    }

    /**
     * Normalizes either a GitHub repo URL (e.g. "https://github.com/user/repo" or "user/repo")
     * or a direct HTTPS manifest JSON URL into the manifest HTTPS endpoint.
     */
    fun normalizeManifestUrl(rawInput: String): String {
        val trimmed = rawInput.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        if (trimmed.endsWith(".json", ignoreCase = true)) return trimmed

        val withoutScheme = trimmed
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
        val parts = withoutScheme.split('/').filter { it.isNotBlank() }
        if (parts.size == 2 && !trimmed.contains("://") ||
            (trimmed.contains("github.com/", ignoreCase = true) && parts.size == 2)
        ) {
            return "https://github.com/${parts[0]}/${parts[1]}/releases/latest/download/update-manifest.json"
        }
        return trimmed
    }

    fun isAllowedHttpsUrl(url: String): Boolean {
        return UpdateTrust.isAllowedOfficialUrl(url)
    }

    /**
     * Checks whether a signed update manifest applies to this device.
     * - Empty targetDeviceUuids = public release for everyone.
     * - Non-empty targetDeviceUuids = strictly restricted to matching UUIDs (fail-closed if malformed).
     */
    fun isManifestTargetedToDevice(manifest: UpdateManifest, deviceIds: Collection<String>): Boolean {
        if (manifest.targetDeviceUuids.isEmpty()) return true
        val normalizedTargets = manifest.targetDeviceUuids
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
        if (normalizedTargets.isEmpty()) return false
        return deviceIds.any { raw ->
            val candidate = raw.trim().lowercase(Locale.ROOT)
            candidate.isNotEmpty() && candidate in normalizedTargets
        }
    }

    fun formatSizeMb(bytes: Long): String {
        if (bytes <= 0L) return "—"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}

data class UpdateSnoozeOption(
    val durationMillis: Long,
    val isQuickChip: Boolean = false,
)

object UpdateSnoozeOptions {
    private const val MINUTE_MS = 60L * 1000L
    private const val HOUR_MS = 60L * MINUTE_MS
    private const val DAY_MS = 24L * HOUR_MS

    const val MIN_DURATION_MILLIS: Long = 10L * MINUTE_MS
    const val MAX_DURATION_MILLIS: Long = 10L * DAY_MS
    const val DEFAULT_DURATION_MILLIS: Long = 1L * DAY_MS

    val steps: List<UpdateSnoozeOption> = listOf(
        UpdateSnoozeOption(10L * MINUTE_MS, isQuickChip = true),
        UpdateSnoozeOption(30L * MINUTE_MS),
        UpdateSnoozeOption(1L * HOUR_MS, isQuickChip = true),
        UpdateSnoozeOption(3L * HOUR_MS),
        UpdateSnoozeOption(6L * HOUR_MS),
        UpdateSnoozeOption(12L * HOUR_MS),
        UpdateSnoozeOption(1L * DAY_MS, isQuickChip = true),
        UpdateSnoozeOption(2L * DAY_MS),
        UpdateSnoozeOption(3L * DAY_MS, isQuickChip = true),
        UpdateSnoozeOption(5L * DAY_MS),
        UpdateSnoozeOption(7L * DAY_MS),
        UpdateSnoozeOption(10L * DAY_MS, isQuickChip = true),
    )

    val quickChips: List<UpdateSnoozeOption> = steps.filter { it.isQuickChip }

    val defaultIndex: Int = steps.indexOfFirst { it.durationMillis == DEFAULT_DURATION_MILLIS }
        .coerceAtLeast(0)

    fun clamp(durationMillis: Long): Long =
        durationMillis.coerceIn(MIN_DURATION_MILLIS, MAX_DURATION_MILLIS)
}

