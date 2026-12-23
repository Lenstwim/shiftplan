package ua.ami.shiftplan

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.db.AppDatabase
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.update.DEFAULT_MANIFEST_URL
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarSafetyTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun verifyIntegrity_returnsTrueForHealthyDatabase() {
        assertTrue(AppDatabase.verifyIntegrity(db))
    }

    @Test
    fun seedDefaultsIfNeeded_preservesUserCalendarEntriesAndRemainsIdempotent() = runTest {
        AppDatabase.seedDefaultsIfNeeded(db)
        val today = LocalDate.of(2026, 12, 23).toEpochDay()
        db.dayEntryDao().upsert(
            DayEntryEntity(
                dateEpochDay = today,
                workedHours = 12.0,
                bonusCzk = 500.0,
                note = "Important shift",
            )
        )

        // Second seed run hits fast-path and must not alter user calendar entries
        AppDatabase.seedDefaultsIfNeeded(db)
        val saved = db.dayEntryDao().getByDate(today)
        assertEquals(12.0, saved?.workedHours ?: 0.0, 0.001)
        assertEquals(500.0, saved?.bonusCzk ?: 0.0, 0.001)
        assertEquals("Important shift", saved?.note)
        assertEquals(4, db.shiftTypeDao().getAll().size)
    }

    @Test
    fun defaultManifestUrl_pointsToLenstwimShiftplan() {
        assertEquals(
            "https://github.com/Lenstwim/shiftplan/releases/latest/download/update-manifest.json",
            DEFAULT_MANIFEST_URL,
        )
    }
}
