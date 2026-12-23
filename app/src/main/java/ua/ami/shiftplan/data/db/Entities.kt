package ua.ami.shiftplan.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "shift_types")
data class ShiftTypeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val shortCode: String,
    val nameKey: String? = null,
    val customName: String = "",
    val colorHex: Long,
    val iconName: String = "work",
    val startMinutes: Int = 360,
    val endMinutes: Int = 840,
    val breakMinutes: Int = 0,
    val isPaid: Boolean = true,
    val sortOrder: Int = 0,
) {
    val rawMinutes: Int
        get() = if (endMinutes >= startMinutes) {
            endMinutes - startMinutes
        } else {
            (1440 - startMinutes) + endMinutes
        }

    val paidHours: Double
        get() = if (!isPaid) 0.0 else maxOf(0.0, (rawMinutes - breakMinutes) / 60.0)

    val isOvernight: Boolean
        get() = endMinutes < startMinutes
}

@Serializable
@Entity(
    tableName = "day_entries",
    foreignKeys = [
        ForeignKey(
            entity = ShiftTypeEntity::class,
            parentColumns = ["id"],
            childColumns = ["shiftTypeId"],
            onDelete = ForeignKey.SET_NULL,
        )
    ],
    indices = [Index(value = ["shiftTypeId"])],
)
data class DayEntryEntity(
    @PrimaryKey val dateEpochDay: Long,
    val shiftTypeId: Long? = null,
    val bonusCzk: Double = 0.0,
    val note: String = "",
    val reminderTimeMinutes: Int? = null,
    val reminderText: String = "",
    val reminderAsAlarm: Boolean = false,
    val photoFileName: String? = null,
    val overrideHourlyRateCzk: Double? = null,
    val workedHours: Double? = null,
) {
    val isEmpty: Boolean
        get() = shiftTypeId == null &&
            workedHours == null &&
            bonusCzk == 0.0 &&
            note.isBlank() &&
            reminderTimeMinutes == null &&
            photoFileName.isNullOrBlank() &&
            overrideHourlyRateCzk == null
}

@Serializable
@Entity(tableName = "monthly_bonuses")
data class MonthlyBonusEntity(
    @PrimaryKey val yearMonth: String,
    val amountCzk: Double = 0.0,
    val note: String = "",
)
