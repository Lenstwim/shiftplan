package ua.ami.shiftplan

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.update.UpdateStore
import ua.ami.shiftplan.data.update.UpdateTrust
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateSecurityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun generateP256KeyPair(): Pair<KeyPair, String> {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        val spkiB64 = Base64.getEncoder().encodeToString(kp.public.encoded)
        return kp to spkiB64
    }

    private fun signSha256Ecdsa(kp: KeyPair, data: ByteArray): String {
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(kp.private)
        sig.update(data)
        return Base64.getEncoder().encodeToString(sig.sign())
    }

    @Test
    fun verifySignature_acceptsValidAndRejectsTamperedWrongOrMissingKey() {
        val (kp, pubSpki) = generateP256KeyPair()
        val (_, otherPubSpki) = generateP256KeyPair()

        val payload = """{"latestVersionCode":4,"latestVersionName":"1.0.3"}""".toByteArray(Charsets.UTF_8)
        val validSig = signSha256Ecdsa(kp, payload)

        assertTrue(UpdateTrust.verifySignature(payload, validSig, pubSpki))

        // 1-byte tamper must fail
        val tampered = payload.copyOf().apply { this[lastIndex - 1] = '5'.code.toByte() }
        assertFalse(UpdateTrust.verifySignature(tampered, validSig, pubSpki))

        // Wrong public key must fail
        assertFalse(UpdateTrust.verifySignature(payload, validSig, otherPubSpki))

        // Empty key or signature must fail closed
        assertFalse(UpdateTrust.verifySignature(payload, validSig, ""))
        assertFalse(UpdateTrust.verifySignature(payload, "", pubSpki))

        // Malformed Base64 must fail closed without throwing
        assertFalse(UpdateTrust.verifySignature(payload, "!!!not-base64!!!", pubSpki))
        assertFalse(UpdateTrust.verifySignature(payload, validSig, "!!!not-base64!!!"))
    }

    @Test
    fun verifyFileSignature_acceptsValidAndRejectsModifiedFile() {
        val (kp, pubSpki) = generateP256KeyPair()
        val patchFile = tempFolder.newFile("patch.spdf")
        val content = ByteArray(4096) { (it * 17 + 3).toByte() }
        patchFile.writeBytes(content)
        val validSig = signSha256Ecdsa(kp, content)

        assertTrue(UpdateTrust.verifyFileSignature(patchFile, validSig, pubSpki))

        content[2048] = (content[2048].toInt() xor 0x01).toByte()
        patchFile.writeBytes(content)
        assertFalse(UpdateTrust.verifyFileSignature(patchFile, validSig, pubSpki))
    }

    @Test
    fun isAllowedOfficialUrl_enforcesExactRepoAndHttpsAllowlist() {
        assertTrue(
            UpdateTrust.isAllowedOfficialUrl(
                "https://github.com/Lenstwim/shiftplan/releases/latest/download/update-manifest.json"
            )
        )
        assertTrue(
            UpdateTrust.isAllowedOfficialUrl(
                "https://github.com/Lenstwim/shiftplan/releases/download/v1.0.3/patch-3-to-4.spdf"
            )
        )
        assertTrue(
            UpdateTrust.isAllowedOfficialUrl(
                "https://objects.githubusercontent.com/github-production-release-asset-2e65be/12345"
            )
        )
        assertTrue(
            UpdateTrust.isAllowedOfficialUrl(
                "https://release-assets.githubusercontent.com/asset/12345"
            )
        )

        // Rejected: HTTP downgrade, wrong repo, spoofed host, userinfo, whitespace
        assertFalse(
            UpdateTrust.isAllowedOfficialUrl(
                "http://github.com/Lenstwim/shiftplan/releases/latest/download/update-manifest.json"
            )
        )
        assertFalse(
            UpdateTrust.isAllowedOfficialUrl(
                "https://github.com/EvilFork/shiftplan/releases/latest/download/update-manifest.json"
            )
        )
        assertFalse(
            UpdateTrust.isAllowedOfficialUrl(
                "https://github.com/Lenstwim/otherrepo/releases/latest/download/update-manifest.json"
            )
        )
        assertFalse(
            UpdateTrust.isAllowedOfficialUrl(
                "https://github.com.evil.com/Lenstwim/shiftplan/releases/latest/download/update-manifest.json"
            )
        )
        assertFalse(
            UpdateTrust.isAllowedOfficialUrl(
                "https://user:pass@github.com/Lenstwim/shiftplan/releases/latest/download/update-manifest.json"
            )
        )
        assertFalse(
            UpdateTrust.isAllowedOfficialUrl(
                "https://evil.example.com/update-manifest.json"
            )
        )
        assertFalse(UpdateTrust.isAllowedOfficialUrl("   "))
    }

    @Test
    fun updateStore_pinsOfficialUrlAndBlocksVersionRollback() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = UpdateStore(context)

        val prefs = store.getState()
        assertEquals(UpdateTrust.OFFICIAL_MANIFEST_URL, prefs.manifestUrl)

        store.recordSeenManifestVersion(10)
        assertEquals(10, store.getState().maxSeenManifestVersion)

        // Lower version must never overwrite the high watermark
        store.recordSeenManifestVersion(7)
        assertEquals(10, store.getState().maxSeenManifestVersion)

        store.saveContentCache(5, """{"version":5}""")
        assertEquals(5, store.getState().appliedContentVersion)

        // Older content.json must be ignored
        store.saveContentCache(3, """{"version":3}""")
        assertEquals(5, store.getState().appliedContentVersion)
        assertEquals("""{"version":5}""", store.getState().cachedContentJson)
    }
}
