package ru.restofleet.console.feature.availability.domain

/** Уровень ячейки тепловой карты (шкала макета: ≥ 99, 95–99, 80–95, < 80, нет данных). */
enum class AvailabilityLevel { Excellent, Good, Degraded, Bad, NoData }

/** Классификация ячеек и итоги по карте: чистые функции без платформы. */
object AvailabilityAnalysis {
    const val EXCELLENT = 0.99
    const val GOOD = 0.95
    const val DEGRADED = 0.80

    fun level(upRatio: Double?): AvailabilityLevel = when {
        upRatio == null -> AvailabilityLevel.NoData
        upRatio >= EXCELLENT -> AvailabilityLevel.Excellent
        upRatio >= GOOD -> AvailabilityLevel.Good
        upRatio >= DEGRADED -> AvailabilityLevel.Degraded
        else -> AvailabilityLevel.Bad
    }

    /** Итоги карты для плиток: доля — взвешенная числом проб, p95 — худшая корзина, простой — по различным инцидентам. */
    fun summary(map: AvailabilityMap, now: Long): AvailabilitySummary {
        val buckets = map.rows.flatMap { it.buckets }.filter { it.upRatio != null && it.samples > 0 }
        val samples = buckets.sumOf { it.samples }
        val ratio = if (samples == 0) null else buckets.sumOf { it.upRatio!! * it.samples } / samples
        val incidents = map.rows.flatMap { it.incidents }.distinctBy { it.id }
        return AvailabilitySummary(
            upRatio = ratio,
            worstP95Ms = map.rows.flatMap { it.buckets }.mapNotNull { it.p95Ms }.maxOrNull(),
            incidents = incidents.size,
            downtimeMin = incidents.sumOf { ((it.to ?: now) - it.from).coerceAtLeast(0) } / MS_PER_MINUTE,
        )
    }

    /** Инциденты, пересекающие корзину `[ts, ts + bucketMs)`. */
    fun incidentsIn(row: RestaurantAvailability, bucket: AvailabilityBucket, bucketMs: Long, now: Long): List<AvailabilityIncident> =
        row.incidents.filter { it.from < bucket.ts + bucketMs && (it.to ?: now) > bucket.ts }

    /** Доли ширины строки `[0, 1]`, занятые инцидентами: полосы под ячейками. */
    fun incidentBands(row: RestaurantAvailability, from: Long, to: Long, now: Long): List<ClosedFloatingPointRange<Double>> {
        val span = (to - from).toDouble()
        if (span <= 0) return emptyList()
        return row.incidents.mapNotNull {
            val start = (it.from.coerceAtLeast(from) - from) / span
            val end = ((it.to ?: now).coerceAtMost(to) - from) / span
            if (end > start) start..end else null
        }
    }

    private const val MS_PER_MINUTE = 60_000L
}

data class AvailabilitySummary(val upRatio: Double?, val worstP95Ms: Long?, val incidents: Int, val downtimeMin: Long)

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
        return two((days + 1).toInt()) + "." + two(month + 1)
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
