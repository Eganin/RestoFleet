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
