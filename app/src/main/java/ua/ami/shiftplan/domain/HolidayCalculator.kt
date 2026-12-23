package ua.ami.shiftplan.domain

import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.HolidayRateScope
import java.time.LocalDate

enum class HolidayCategory {
    CZECH,
    UKRAINIAN,
    CHURCH,
}

data class HolidayItem(
    val date: LocalDate,
    val nameRes: Int,
    val category: HolidayCategory,
    val customTitle: String? = null,
) {
    fun resolveName(context: android.content.Context): String =
        customTitle?.takeIf { it.isNotBlank() } ?: context.getString(nameRes)
}

object HolidayCalculator {
    private val cache = mutableMapOf<Int, Map<LocalDate, List<HolidayItem>>>()
    @Volatile
    private var remoteHolidaysByDate: Map<LocalDate, List<HolidayItem>> = emptyMap()

    fun setRemoteHolidays(items: List<HolidayItem>) {
        remoteHolidaysByDate = items.groupBy { it.date }
    }

    @Synchronized
    fun getAllHolidaysForYear(year: Int): Map<LocalDate, List<HolidayItem>> {
        cache[year]?.let { return it }
        val list = mutableListOf<HolidayItem>()

        // Czech public holidays (13 days, Act No. 245/2000)
        val westernEaster = gregorianEaster(year)
        list += HolidayItem(LocalDate.of(year, 1, 1), R.string.hol_cz_new_year, HolidayCategory.CZECH)
        list += HolidayItem(westernEaster.minusDays(2), R.string.hol_cz_good_friday, HolidayCategory.CZECH)
        list += HolidayItem(westernEaster.plusDays(1), R.string.hol_cz_easter_monday, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 5, 1), R.string.hol_cz_labour, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 5, 8), R.string.hol_cz_victory, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 7, 5), R.string.hol_cz_cyril, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 7, 6), R.string.hol_cz_hus, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 9, 28), R.string.hol_cz_wenceslas, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 10, 28), R.string.hol_cz_independence, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 11, 17), R.string.hol_cz_freedom, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 12, 24), R.string.hol_cz_christmas_eve, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 12, 25), R.string.hol_cz_christmas_1, HolidayCategory.CZECH)
        list += HolidayItem(LocalDate.of(year, 12, 26), R.string.hol_cz_christmas_2, HolidayCategory.CZECH)

        // Ukrainian public holidays (Art. 73 KZpP)
        val orthodoxEaster = orthodoxEaster(year)
        list += HolidayItem(LocalDate.of(year, 1, 1), R.string.hol_ua_new_year, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 3, 8), R.string.hol_ua_women, HolidayCategory.UKRAINIAN)
        list += HolidayItem(orthodoxEaster, R.string.hol_ua_easter, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 5, 1), R.string.hol_ua_labour, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 5, 8), R.string.hol_ua_victory, HolidayCategory.UKRAINIAN)
        list += HolidayItem(orthodoxEaster.plusDays(49), R.string.hol_ua_trinity, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 6, 28), R.string.hol_ua_constitution, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 7, 15), R.string.hol_ua_statehood, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 8, 24), R.string.hol_ua_independence, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 10, 1), R.string.hol_ua_defenders, HolidayCategory.UKRAINIAN)
        list += HolidayItem(LocalDate.of(year, 12, 25), R.string.hol_ua_christmas, HolidayCategory.UKRAINIAN)

        // Church holidays (New Julian OCU/UGCC + Orthodox Paschalion)
        list += HolidayItem(LocalDate.of(year, 1, 6), R.string.hol_ch_epiphany, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 2, 2), R.string.hol_ch_presentation, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 3, 25), R.string.hol_ch_annunciation, HolidayCategory.CHURCH)
        list += HolidayItem(orthodoxEaster.minusDays(7), R.string.hol_ch_palm_sunday, HolidayCategory.CHURCH)
        list += HolidayItem(orthodoxEaster, R.string.hol_ch_easter, HolidayCategory.CHURCH)
        list += HolidayItem(orthodoxEaster.plusDays(39), R.string.hol_ch_ascension, HolidayCategory.CHURCH)
        list += HolidayItem(orthodoxEaster.plusDays(49), R.string.hol_ch_pentecost, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 8, 6), R.string.hol_ch_transfiguration, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 8, 15), R.string.hol_ch_dormition, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 9, 8), R.string.hol_ch_nativity_mary, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 9, 14), R.string.hol_ch_exaltation, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 10, 1), R.string.hol_ch_pokrova, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 11, 21), R.string.hol_ch_entry_mary, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 12, 6), R.string.hol_ch_nicholas, HolidayCategory.CHURCH)
        list += HolidayItem(LocalDate.of(year, 12, 25), R.string.hol_ch_christmas, HolidayCategory.CHURCH)

        val grouped = list.groupBy { it.date }
        cache[year] = grouped
        return grouped
    }

    fun getEnabledHolidaysForDate(date: LocalDate, settings: AppSettings): List<HolidayItem> {
        val builtIn = getAllHolidaysForYear(date.year)[date]
        val remote = remoteHolidaysByDate[date]
        if (builtIn.isNullOrEmpty() && remote.isNullOrEmpty()) return emptyList()
        val all = when {
            remote.isNullOrEmpty() -> builtIn!!
            builtIn.isNullOrEmpty() -> remote
            else -> builtIn + remote
        }
        return all.filter { item ->
            when (item.category) {
                HolidayCategory.CZECH -> settings.enableCzechHolidays
                HolidayCategory.UKRAINIAN -> settings.enableUkrainianHolidays
                HolidayCategory.CHURCH -> settings.enableChurchHolidays
            }
        }
    }

    fun isPaidHoliday(date: LocalDate, settings: AppSettings): Boolean {
        val builtIn = getAllHolidaysForYear(date.year)[date]
        val remote = remoteHolidaysByDate[date]
        if (builtIn.isNullOrEmpty() && remote.isNullOrEmpty()) return false
        return when (settings.holidayRateScope) {
            HolidayRateScope.CZECH_ONLY ->
                (builtIn != null && builtIn.any { it.category == HolidayCategory.CZECH }) ||
                    (remote != null && remote.any { it.category == HolidayCategory.CZECH })
            HolidayRateScope.ALL_ENABLED -> getEnabledHolidaysForDate(date, settings).isNotEmpty()
        }
    }

    // Anonymous Gregorian algorithm for Western Easter
    fun gregorianEaster(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    // Meeus Julian Easter algorithm converted to Gregorian calendar (accurate for 1900–2099 and beyond)
    fun orthodoxEaster(year: Int): LocalDate {
        val a = year % 4
        val b = year % 7
        val c = year % 19
        val d = (19 * c + 15) % 30
        val e = (2 * a + 4 * b - d + 34) % 7
        val month = (d + e + 114) / 31
        val day = ((d + e + 114) % 31) + 1
        val julianOffsetDays = (year / 100) - (year / 400) - 2
        return LocalDate.of(year, month, day).plusDays(julianOffsetDays.toLong())
    }
}
