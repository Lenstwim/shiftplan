package ua.ami.shiftplan

import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ua.ami.shiftplan.data.update.DeltaPatchException
import ua.ami.shiftplan.data.update.DeltaPatcher
import ua.ami.shiftplan.data.update.PatchDescriptor
import ua.ami.shiftplan.data.update.UpdateManifest
import ua.ami.shiftplan.data.update.UpdatePlanner
import ua.ami.shiftplan.data.update.UpdateSelection
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class UpdateSystemTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun applyPatch_roundTripReconstructsExactBytes() {
        val oldBytes = ByteArray(10_000) { i -> ((i * 31 + 7) % 256).toByte() }
        val changedTail = "NEW_RELEASE_CONTENT_v1.0.3".toByteArray(Charsets.UTF_8)
        val newBytes = oldBytes.copyOfRange(0, 8_000) + changedTail + oldBytes.copyOfRange(8_000, 10_000)

        val oldFile = tempFolder.newFile("old.apk").apply { writeBytes(oldBytes) }
        val patchFile = tempFolder.newFile("update.spdf").apply {
            writeBytes(
                buildSpdfPatch(
                    expectedNewBytes = newBytes,
                    commands = listOf(
                        Cmd.Copy(0L, 8_000),
                        Cmd.Data(changedTail),
                        Cmd.Copy(8_000L, 2_000),
                    ),
                )
            )
        }
        val outFile = File(tempFolder.root, "out.apk")

        val progressEvents = mutableListOf<Float>()
        DeltaPatcher.applyPatch(
            oldFile = oldFile,
            patchFile = patchFile,
            outputFile = outFile,
            expectedManifestSha256Hex = DeltaPatcher.sha256Hex(newBytes),
            onProgress = { progressEvents.add(it) },
        )

        assertTrue(outFile.exists())
        assertArrayEquals(newBytes, outFile.readBytes())
        assertEquals(1f, progressEvents.last(), 0.001f)
    }

    @Test
    fun applyPatch_corruptHeaderDeletesOutputAndThrows() {
        val oldFile = tempFolder.newFile("old2.apk").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val badPatch = tempFolder.newFile("bad.spdf").apply { writeBytes("NOT_A_PATCH".toByteArray()) }
        val outFile = File(tempFolder.root, "out2.apk")

        try {
            DeltaPatcher.applyPatch(oldFile, badPatch, outFile)
            fail("Expected DeltaPatchException")
        } catch (_: DeltaPatchException) {
            assertFalse(outFile.exists())
        }
    }

    @Test
    fun applyPatch_sha256MismatchAgainstManifestDeletesOutput() {
        val oldBytes = "hello world".toByteArray()
        val newBytes = "hello ShiftPlan".toByteArray()
        val oldFile = tempFolder.newFile("old3.apk").apply { writeBytes(oldBytes) }
        val patchFile = tempFolder.newFile("ok.spdf").apply {
            writeBytes(
                buildSpdfPatch(
                    expectedNewBytes = newBytes,
                    commands = listOf(
                        Cmd.Copy(0L, 6),
                        Cmd.Data("ShiftPlan".toByteArray()),
                    ),
                )
            )
        }
        val outFile = File(tempFolder.root, "out3.apk")

        try {
            DeltaPatcher.applyPatch(
                oldFile = oldFile,
                patchFile = patchFile,
                outputFile = outFile,
                expectedManifestSha256Hex = "0".repeat(64),
            )
            fail("Expected DeltaPatchException for manifest SHA-256 mismatch")
        } catch (_: DeltaPatchException) {
            assertFalse(outFile.exists())
        }
    }

    @Test
    fun applyPatch_outOfBoundsCopyRejectedAndDeletesOutput() {
        val oldBytes = byteArrayOf(1, 2, 3, 4)
        val newBytes = byteArrayOf(1, 2, 3, 4, 5, 6)
        val oldFile = tempFolder.newFile("old4.apk").apply { writeBytes(oldBytes) }
        val patchFile = tempFolder.newFile("oob.spdf").apply {
            writeBytes(
                buildSpdfPatch(
                    expectedNewBytes = newBytes,
                    commands = listOf(Cmd.Copy(0L, 6)),
                )
            )
        }
        val outFile = File(tempFolder.root, "out4.apk")

        try {
            DeltaPatcher.applyPatch(oldFile, patchFile, outFile)
            fail("Expected DeltaPatchException for out-of-bounds COPY")
        } catch (_: DeltaPatchException) {
            assertFalse(outFile.exists())
        }
    }

    @Test
    fun chooseDownload_selectsPatchWhenSmallerThan70Percent() {
        val sha = "a".repeat(64)
        val manifest = UpdateManifest(
            latestVersionCode = 4,
            latestVersionName = "1.0.3",
            fullApkUrl = "https://github.com/Lenstwim/shiftplan/releases/download/v1.0.3/app.apk",
            fullApkSizeBytes = 10_000_000L,
            fullApkSha256 = sha,
            patches = listOf(
                PatchDescriptor(
                    fromVersionCode = 3,
                    url = "https://github.com/Lenstwim/shiftplan/releases/download/v1.0.3/patch.spdf",
                    sizeBytes = 600_000L,
                    sha256 = sha,
                )
            ),
        )
        val selection = UpdatePlanner.chooseDownload(manifest, installedVersionCode = 3)
        assertTrue(selection is UpdateSelection.Patch)
        assertEquals(600_000L, selection.sizeBytes)
    }

    @Test
    fun chooseDownload_fallsBackToFullApkWhenPatchTooLargeOrMissingOrHttp() {
        val sha = "b".repeat(64)
        val manifestTooLarge = UpdateManifest(
            latestVersionCode = 4,
            latestVersionName = "1.0.3",
            fullApkUrl = "https://github.com/Lenstwim/shiftplan/releases/download/v1.0.3/app.apk",
            fullApkSizeBytes = 10_000_000L,
            fullApkSha256 = sha,
            patches = listOf(
                PatchDescriptor(
                    fromVersionCode = 3,
                    url = "https://github.com/Lenstwim/shiftplan/releases/download/v1.0.3/patch.spdf",
                    sizeBytes = 7_500_000L,
                    sha256 = sha,
                )
            ),
        )
        assertTrue(UpdatePlanner.chooseDownload(manifestTooLarge, 3) is UpdateSelection.FullApk)
        assertTrue(UpdatePlanner.chooseDownload(manifestTooLarge, 2) is UpdateSelection.FullApk)

        val manifestHttpPatch = manifestTooLarge.copy(
            patches = listOf(
                PatchDescriptor(
                    fromVersionCode = 3,
                    url = "http://github.com/Lenstwim/shiftplan/releases/download/v1.0.3/patch.spdf",
                    sizeBytes = 100_000L,
                    sha256 = sha,
                )
            )
        )
        assertTrue(UpdatePlanner.chooseDownload(manifestHttpPatch, 3) is UpdateSelection.FullApk)
    }

    @Test
    fun normalizeManifestUrl_handlesRepoSlugGithubUrlAndDirectJson() {
        assertEquals(
            "https://github.com/ami/shiftplan/releases/latest/download/update-manifest.json",
            UpdatePlanner.normalizeManifestUrl("ami/shiftplan"),
        )
        assertEquals(
            "https://github.com/ami/shiftplan/releases/latest/download/update-manifest.json",
            UpdatePlanner.normalizeManifestUrl("https://github.com/ami/shiftplan/"),
        )
        assertEquals(
            "https://example.com/custom/update-manifest.json",
            UpdatePlanner.normalizeManifestUrl("https://example.com/custom/update-manifest.json"),
        )
        assertEquals("", UpdatePlanner.normalizeManifestUrl("   "))
    }

    @Test
    fun manifestDeserialization_andLocalizedChangelogFallback() {
        val raw = """
            {
              "latestVersionCode": 5,
              "latestVersionName": "1.0.4",
              "changelog": {
                "ru": ["Улучшены обновления"],
                "en": ["Improved updates"]
              },
              "fullApkUrl": "https://github.com/ami/shiftplan/releases/download/v1.0.4/ShiftPlan.apk",
              "fullApkSizeBytes": 8000000,
              "fullApkSha256": "${"c".repeat(64)}",
              "unknownFutureField": true
            }
        """.trimIndent()
        val manifest = Json { ignoreUnknownKeys = true }.decodeFromString<UpdateManifest>(raw)
        assertEquals(5, manifest.latestVersionCode)
        assertEquals(listOf("Улучшены обновления"), manifest.localizedChangelog("ru"))
        assertEquals(listOf("Improved updates"), manifest.localizedChangelog("en"))
        // Falls back to ru when uk/cs missing
        assertEquals(listOf("Улучшены обновления"), manifest.localizedChangelog("cs"))
    }

    private sealed interface Cmd {
        data class Copy(val offset: Long, val length: Int) : Cmd
        data class Data(val bytes: ByteArray) : Cmd
    }

    private fun buildSpdfPatch(expectedNewBytes: ByteArray, commands: List<Cmd>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { header ->
            header.write(DeltaPatcher.MAGIC)
            header.writeShort(DeltaPatcher.FORMAT_VERSION)
            header.writeLong(expectedNewBytes.size.toLong())
            header.write(MessageDigest.getInstance("SHA-256").digest(expectedNewBytes))
        }
        GZIPOutputStream(out).use { gz ->
            DataOutputStream(gz).use { dos ->
                for (cmd in commands) {
                    when (cmd) {
                        is Cmd.Copy -> {
                            dos.writeByte(DeltaPatcher.CMD_COPY)
                            dos.writeLong(cmd.offset)
                            dos.writeInt(cmd.length)
                        }
                        is Cmd.Data -> {
                            dos.writeByte(DeltaPatcher.CMD_DATA)
                            dos.writeInt(cmd.bytes.size)
                            dos.write(cmd.bytes)
                        }
                    }
                }
                dos.writeByte(DeltaPatcher.CMD_END)
            }
        }
        return out.toByteArray()
    }
}
