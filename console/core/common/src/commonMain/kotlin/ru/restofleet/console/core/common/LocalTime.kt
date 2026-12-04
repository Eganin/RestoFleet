package ru.restofleet.console.core.common

import kotlin.math.roundToInt

/** Время для подписей без платформенного календаря: смещение местного пояса задаёт вызывающий (минуты от UTC). */
object LocalTime {
    private const val MS_PER_MINUTE = 60_000L
    private const val MINUTES_PER_HOUR = 60
    private const val MINUTES_PER_DAY = 1_440L
    @Suppress("MagicNumber") // таблица григорианского календаря
    private val MONTH_DAYS = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

    /** `14:05`. */
    fun hhmm(epochMs: Long, offsetMinutes: Int): String {
        val minuteOfDay = (epochMs.floorDiv(MS_PER_MINUTE) + offsetMinutes).mod(MINUTES_PER_DAY).toInt()
        return two(minuteOfDay / MINUTES_PER_HOUR) + ":" + two(minuteOfDay % MINUTES_PER_HOUR)
    }

    /** `05.12` — день и месяц по григорианскому календарю. */
    fun dayMonth(epochMs: Long, offsetMinutes: Int): String {
        val (_, month, day) = civil(epochMs, offsetMinutes)
        return two(day) + "." + two(month)
    }

    /** `2026-12-05` — для имён файлов и подписей периода. */
    fun isoDate(epochMs: Long, offsetMinutes: Int): String {
        val (year, month, day) = civil(epochMs, offsetMinutes)
        return "$year-" + two(month) + "-" + two(day)
    }

    /** `05.12 14:05`. */
    fun dayMonthTime(epochMs: Long, offsetMinutes: Int): String = dayMonth(epochMs, offsetMinutes) + " " + hhmm(epochMs, offsetMinutes)

    private fun civil(epochMs: Long, offsetMinutes: Int): Triple<Int, Int, Int> {
        var days = (epochMs.floorDiv(MS_PER_MINUTE) + offsetMinutes).floorDiv(MINUTES_PER_DAY) // дней от 1970-01-01
        var year = EPOCH_YEAR
        while (true) {
            val length = if (leap(year)) DAYS_LEAP else DAYS_YEAR
            if (days < length) break
            days -= length
            year++
        }
        var month = 0
        while (true) {
            val length = MONTH_DAYS[month] + if (month == 1 && leap(year)) 1 else 0
            if (days < length) break
            days -= length
            month++
        }
        return Triple(year, month + 1, days.toInt() + 1)
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private fun leap(year: Int) = year % LEAP_CYCLE == 0 && (year % CENTURY != 0 || year % LEAP_CENTURY == 0)

    private const val EPOCH_YEAR = 1970
    private const val LEAP_CYCLE = 4
    private const val CENTURY = 100
    private const val LEAP_CENTURY = 400
    private const val DAYS_YEAR = 365L
    private const val DAYS_LEAP = 366L
}

/** Проценты с одним знаком: `0.9921` → `99.2 %`. */
object Percent {
    private const val HUNDRED = 100
    private const val TENTHS = 10

    fun format(ratio: Double): String {
        val tenths = (ratio * HUNDRED * TENTHS).roundToInt()
        return "${tenths / TENTHS}.${tenths % TENTHS} %"
    }
}
