package ua.ami.shiftplan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.backup.CloudBackupManager
import ua.ami.shiftplan.data.prefs.ExtrasStore
import ua.ami.shiftplan.domain.WeatherRepository
import ua.ami.shiftplan.platform.HourlySyncScheduler
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkExtrasTest {

    @Test
    fun cloudBackup_encryptDecryptRoundTripAndTamperDetection() {
        val sample = "ShiftPlan backup zip bytes 1234567890".toByteArray(Charsets.UTF_8)
        val encrypted = CloudBackupManager.encryptBytes(sample, "StrongPass!2026")

        assertTrue(CloudBackupManager.isEncryptedPayload(encrypted))
        assertFalse(CloudBackupManager.isEncryptedPayload(sample))

        val decrypted = CloudBackupManager.decryptBytes(encrypted, "StrongPass!2026")
        assertArrayEquals(sample, decrypted)

        var wrongPassFailed = false
        try {
            CloudBackupManager.decryptBytes(encrypted, "WrongPass")
        } catch (_: AEADBadTagException) {
            wrongPassFailed = true
        }
        assertTrue("Wrong password must fail AES-GCM auth tag verification", wrongPassFailed)

        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        var tamperFailed = false
        try {
            CloudBackupManager.decryptBytes(tampered, "StrongPass!2026")
        } catch (_: AEADBadTagException) {
            tamperFailed = true
        }
        assertTrue("Tampered ciphertext must fail AES-GCM auth tag verification", tamperFailed)
    }

    @Test
    fun weatherRepository_parsesOpenMeteoForecastJson() {
        val ctx = RuntimeEnvironment.getApplication()
        val repo = WeatherRepository(ExtrasStore(ctx))
        val sampleJson = """
            {
              "daily": {
                "time": ["2026-12-24", "2026-12-25"],
                "weather_code": [71, 0],
                "temperature_2m_max": [1.4, 3.8],
                "temperature_2m_min": [-2.9, -1.2],
                "precipitation_probability_max": [65, 5]
              }
            }
        """.trimIndent()

        val parsed = repo.parseForecastJson(sampleJson)
        assertEquals(2, parsed.size)
        val dec24 = parsed["2026-12-24"]!!
        assertEquals(71, dec24.weatherCode)
        assertEquals(65, dec24.precipProbPercent)
        assertEquals("❄️ 1°", WeatherRepository.formatShortBadge(dec24))

        val dec25 = parsed["2026-12-25"]!!
        assertEquals("☀️ 4°", WeatherRepository.formatShortBadge(dec25))
    }

    @Test
    fun hourlySync_percentDeltaCalculation() {
        assertEquals(0.0, HourlySyncScheduler.percentDelta(0.0, 2.0), 0.0001)
        assertEquals(10.0, HourlySyncScheduler.percentDelta(2.0, 2.2), 0.0001)
        assertEquals(-5.0, HourlySyncScheduler.percentDelta(2.0, 1.9), 0.0001)
    }
}
