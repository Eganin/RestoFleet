package ru.restofleet.server.domain.fake

import ru.restofleet.server.domain.availability.AvailabilityRepository
import ru.restofleet.server.domain.availability.AvailabilitySource
import ru.restofleet.server.domain.availability.BucketPlan
import ru.restofleet.server.domain.availability.LatencyHistogram
import ru.restofleet.server.domain.availability.TargetSample
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.report.DeviceUptime
import ru.restofleet.server.domain.report.ReportRepository
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.DeviceId

/** Сырая проба для фейка доступности: ресторан уже известен (в БД — JOIN `devices`). */
data class FakeProbe(
    val restaurantId: RestaurantId,
    val target: String,
    val ts: Long,
    val ok: Boolean,
    val totalMs: Long,
)

/** Доступность по [DbState.probeSamples]: сырые корзины — точный p95 (nearest rank), часовые — гистограмма. */
class FakeAvailabilityRepository(private val db: InMemoryDb) : AvailabilityRepository {
    /** Последний набор ресторанов, переданный в [buckets] (RV-17: фильтр — в запросе). */
    var lastRestaurantIds: Set<RestaurantId>? = null
        private set

    override suspend fun buckets(
        target: String,
        plan: BucketPlan,
        restaurantIds: Set<RestaurantId>?,
    ): List<TargetSample> = db.read { s ->
        lastRestaurantIds = restaurantIds
        s.probeSamples.filter { it.target == target && it.ts >= plan.from && it.ts < plan.to }
            .filter { restaurantIds == null || it.restaurantId in restaurantIds }
            .groupBy { it.restaurantId to floor(it.ts, plan.size.millis) }
            .map { (key, rows) -> sample(key.first, key.second, rows, plan.size.source == AvailabilitySource.RAW) }
    }

    override suspend fun totals(target: String, window: Window): List<TargetSample> = db.read { s ->
        s.probeSamples.filter { it.target == target && floor(it.ts, HOUR) >= floor(window.from, HOUR) }
            .filter { floor(it.ts, HOUR) < window.to }
            .groupBy { it.restaurantId }
            .map { (restaurant, rows) -> sample(restaurant, window.from, rows, exact = false) }
    }

    private fun sample(restaurant: RestaurantId, ts: Long, rows: List<FakeProbe>, exact: Boolean): TargetSample {
        val ok = rows.filter { it.ok }.map { it.totalMs }.sorted()
        val histogram = LatencyHistogram(
            ok.size.toLong(),
            LatencyHistogram.BOUNDS.map { bound -> ok.count { it <= bound }.toLong() },
            ok.maxOrNull(),
        )
        val p95 = if (exact && ok.isNotEmpty()) ok[((ok.size * 95 + 99) / 100) - 1] else null
        return TargetSample(
            restaurant, ts, rows.size.toLong(), ok.size.toLong(), p95, histogram.takeUnless { exact },
        )
    }

    private fun floor(ts: Long, step: Long) = Math.floorDiv(ts, step) * step

    private companion object {
        const val HOUR = 3_600_000L
    }
}

/** Отчёты по фейковой БД: время online — по пересечению сессий с окном, тревоги — открытые в окне. */
class FakeReportRepository(private val db: InMemoryDb) : ReportRepository {
    override suspend fun deviceUptime(window: Window, now: Long): List<DeviceUptime> = db.read { s ->
        val end = minOf(window.to, now)
        s.devices.values.filter { !it.isDecommissioned && it.createdAt < window.to }.map { d ->
            val online = s.sessions.filter { it.deviceId == d.id }.sumOf { session ->
                val until = minOf(session.disconnectedAt ?: end, end)
                (until - maxOf(session.connectedAt, window.from)).coerceAtLeast(0)
            }
            DeviceUptime(d.id, d.name, d.restaurantId, d.createdAt, online)
        }
    }

    override suspend fun alertCounts(window: Window): Map<DeviceId, Int> = db.read { s ->
        s.alerts.values.filter { it.openedAt >= window.from && it.openedAt < window.to }
            .groupingBy { it.deviceId }.eachCount()
    }
}
