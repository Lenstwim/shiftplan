package ua.ami.shiftplan.data.update

import java.net.URI
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale

/**
 * Cryptographic trust anchor for ShiftPlan's official open-source update channel.
 *
 * Anyone can copy the source code from GitHub, but only the author holding the local
 * private key can sign valid manifests, reference data, and delta patches.
 */
object UpdateTrust {
    const val OFFICIAL_REPO = "Lenstwim/shiftplan"
    const val OFFICIAL_MANIFEST_URL =
        "https://github.com/$OFFICIAL_REPO/releases/latest/download/update-manifest.json"
    const val OFFICIAL_MANIFEST_SIG_URL =
        "https://github.com/$OFFICIAL_REPO/releases/latest/download/update-manifest.json.sig"

    /**
     * Base64-encoded SPKI DER ECDSA P-256 (secp256r1) public key.
     * Generated once on the developer's PC by `python3 tools/generate_update_keys.py`,
     * which writes the private key OUTSIDE Git and fills this constant automatically.
     * Empty string means fail-closed: no unsigned remote update will be accepted.
     */
    const val PUBLIC_KEY_SPKI_BASE64: String = ""

    private val ALLOWED_RELEASE_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    private val OFFICIAL_PATH_PREFIX = "/$OFFICIAL_REPO/releases/".lowercase(Locale.ROOT)

    fun isPublicKeyConfigured(overrideBase64: String = PUBLIC_KEY_SPKI_BASE64): Boolean =
        overrideBase64.isNotBlank()

    /**
     * Strict HTTPS allowlist preventing URL spoofing, evil subdomains (e.g. github.com.evil.com),
     * HTTP downgrades, and open redirects outside official GitHub Releases infrastructure.
     */
    fun isAllowedOfficialUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host !in ALLOWED_RELEASE_HOSTS) return false
        if (host == "github.com") {
            val path = uri.path?.lowercase(Locale.ROOT) ?: return false
            if (!path.startsWith(OFFICIAL_PATH_PREFIX)) return false
        }
        return true
    }

    /**
     * Verifies a detached DER-encoded ECDSA P-256 (SHA256withECDSA) signature.
     * Always fails closed when the public key is missing, malformed, or signature does not match.
     */
    fun verifySignature(
        payload: ByteArray,
        signatureBase64: String,
        publicKeySpkiBase64: String = PUBLIC_KEY_SPKI_BASE64,
    ): Boolean {
        if (publicKeySpkiBase64.isBlank() || signatureBase64.isBlank()) return false
        return runCatching {
            val keyBytes = Base64.getDecoder().decode(publicKeySpkiBase64.trim())
            val sigBytes = Base64.getDecoder().decode(signatureBase64.trim().replace("\\s+".toRegex(), ""))
            val publicKey: PublicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(keyBytes))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(payload)
            verifier.verify(sigBytes)
        }.getOrDefault(false)
    }

    fun verifyFileSignature(
        file: java.io.File,
        signatureBase64: String,
        publicKeySpkiBase64: String = PUBLIC_KEY_SPKI_BASE64,
    ): Boolean {
        if (!file.exists() || !file.isFile) return false
        if (publicKeySpkiBase64.isBlank() || signatureBase64.isBlank()) return false
        return runCatching {
            val keyBytes = Base64.getDecoder().decode(publicKeySpkiBase64.trim())
            val sigBytes = Base64.getDecoder().decode(signatureBase64.trim().replace("\\s+".toRegex(), ""))
            val publicKey: PublicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(keyBytes))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            val buf = ByteArray(64 * 1024)
            java.io.FileInputStream(file).use { fis ->
                while (true) {
                    val read = fis.read(buf)
                    if (read == -1) break
                    verifier.update(buf, 0, read)
                }
            }
            verifier.verify(sigBytes)
        }.getOrDefault(false)
    }
}
