package ua.ami.shiftplan.data.update

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

class DeltaPatchException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Pure Kotlin streaming binary delta patcher using the compact SPDF1 format:
 *
 * Raw 48-byte header:
 *   [0..5]   ASCII magic "SPDF1\0"
 *   [6..7]   format version (u16 BE, currently 1)
 *   [8..15]  expected new APK size (u64 BE)
 *   [16..47] expected new APK SHA-256 (32 raw bytes)
 *
 * Followed by a GZIP stream of sequential commands:
 *   0x01 COPY: offset (u64 BE), length (u32 BE) -> copy from oldFile[offset .. offset+length)
 *   0x02 DATA: length (u32 BE), raw bytes       -> write literal bytes
 *   0x00 END : end of patch stream
 *
 * Zero native dependencies, constant memory footprint, byte-exact APK reconstruction
 * preserving the original release signature.
 */
object DeltaPatcher {
    val MAGIC = "SPDF1\u0000".toByteArray(Charsets.US_ASCII)
    const val FORMAT_VERSION: Int = 1
    const val CMD_END: Int = 0x00
    const val CMD_COPY: Int = 0x01
    const val CMD_DATA: Int = 0x02

    private const val MAX_OUTPUT_BYTES = 200L * 1024L * 1024L // 200 MB
    private const val MAX_DATA_CHUNK_BYTES = 16L * 1024L * 1024L // 16 MB
    private const val IO_BUFFER_SIZE = 64 * 1024

    fun applyPatch(
        oldFile: File,
        patchFile: File,
        outputFile: File,
        expectedManifestSha256Hex: String? = null,
        onProgress: (Float) -> Unit = {},
    ) {
        if (!oldFile.exists() || !oldFile.isFile) {
            throw DeltaPatchException("Installed APK not readable")
        }
        if (!patchFile.exists() || !patchFile.isFile) {
            throw DeltaPatchException("Patch file missing")
        }

        val oldSize = oldFile.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(IO_BUFFER_SIZE)
        var writtenBytes = 0L

        try {
            FileInputStream(patchFile).use { fis ->
                val rawHeader = DataInputStream(BufferedInputStream(fis, IO_BUFFER_SIZE))
                val magic = ByteArray(MAGIC.size)
                rawHeader.readFully(magic)
                if (!magic.contentEquals(MAGIC)) {
                    throw DeltaPatchException("Invalid patch header")
                }

                val version = rawHeader.readUnsignedShort()
                if (version != FORMAT_VERSION) {
                    throw DeltaPatchException("Unsupported patch version: $version")
                }

                val expectedNewSize = rawHeader.readLong()
                if (expectedNewSize <= 0L || expectedNewSize > MAX_OUTPUT_BYTES) {
                    throw DeltaPatchException("Invalid expected output size: $expectedNewSize")
                }

                val expectedHeaderHash = ByteArray(32)
                rawHeader.readFully(expectedHeaderHash)

                GZIPInputStream(rawHeader, IO_BUFFER_SIZE).use { gz ->
                    val commands = DataInputStream(BufferedInputStream(gz, IO_BUFFER_SIZE))
                    RandomAccessFile(oldFile, "r").use { oldRaf ->
                        outputFile.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(outputFile), IO_BUFFER_SIZE).use { out ->
                            while (true) {
                                val cmd = commands.read()
                                if (cmd == -1 || cmd == CMD_END) break
                                when (cmd) {
                                    CMD_COPY -> {
                                        val offset = commands.readLong()
                                        val length = commands.readInt().toLong() and 0xFFFF_FFFFL
                                        if (offset < 0L || length <= 0L || offset + length > oldSize) {
                                            throw DeltaPatchException("Out-of-bounds COPY command")
                                        }
                                        if (writtenBytes + length > expectedNewSize) {
                                            throw DeltaPatchException("Output size overflow during COPY")
                                        }
                                        oldRaf.seek(offset)
                                        var remaining = length
                                        while (remaining > 0L) {
                                            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                                            oldRaf.readFully(buffer, 0, toRead)
                                            out.write(buffer, 0, toRead)
                                            digest.update(buffer, 0, toRead)
                                            remaining -= toRead
                                            writtenBytes += toRead
                                        }
                                    }
                                    CMD_DATA -> {
                                        val length = commands.readInt().toLong() and 0xFFFF_FFFFL
                                        if (length <= 0L || length > MAX_DATA_CHUNK_BYTES) {
                                            throw DeltaPatchException("Invalid DATA chunk length: $length")
                                        }
                                        if (writtenBytes + length > expectedNewSize) {
                                            throw DeltaPatchException("Output size overflow during DATA")
                                        }
                                        var remaining = length
                                        while (remaining > 0L) {
                                            val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                                            commands.readFully(buffer, 0, toRead)
                                            out.write(buffer, 0, toRead)
                                            digest.update(buffer, 0, toRead)
                                            remaining -= toRead
                                            writtenBytes += toRead
                                        }
                                    }
                                    else -> throw DeltaPatchException("Unknown patch opcode: $cmd")
                                }
                                onProgress((writtenBytes.toFloat() / expectedNewSize.toFloat()).coerceIn(0f, 1f))
                            }
                            out.flush()
                        }
                    }
                }

                if (writtenBytes != expectedNewSize) {
                    throw DeltaPatchException("Size mismatch: expected $expectedNewSize, got $writtenBytes")
                }

                val actualHash = digest.digest()
                if (!actualHash.contentEquals(expectedHeaderHash)) {
                    throw DeltaPatchException("Patched APK SHA-256 mismatch against patch header")
                }

                if (!expectedManifestSha256Hex.isNullOrBlank()) {
                    val actualHex = actualHash.toHexString()
                    if (!actualHex.equals(expectedManifestSha256Hex.trim(), ignoreCase = true)) {
                        throw DeltaPatchException("Patched APK SHA-256 mismatch against manifest")
                    }
                }
            }
            onProgress(1f)
        } catch (e: DeltaPatchException) {
            outputFile.delete()
            throw e
        } catch (e: Exception) {
            outputFile.delete()
            throw DeltaPatchException("Patch application failed: ${e.message}", e)
        }
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(IO_BUFFER_SIZE)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHexString()
    }

    fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    }

    private fun ByteArray.toHexString(): String = buildString(size * 2) {
        for (b in this@toHexString) {
            val v = b.toInt() and 0xFF
            append(HEX_CHARS[v ushr 4])
            append(HEX_CHARS[v and 0x0F])
        }
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
