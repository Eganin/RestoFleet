package ru.restofleet.server.data.db

import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.IntegerColumnType
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.javatime.JavaOffsetDateTimeColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import ru.restofleet.server.domain.availability.AvailabilityRepository
import ru.restofleet.server.domain.availability.AvailabilitySource
import ru.restofleet.server.domain.availability.BucketPlan
import ru.restofleet.server.domain.availability.LatencyHistogram
import ru.restofleet.server.domain.availability.TargetSample
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.report.DeviceUptime
import ru.restofleet.server.domain.report.ReportRepository
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.DeviceId
import java.sql.ResultSet
import java.util.UUID

/**
 * Доступность целей (FR-BE-38; реш. 621, 657): корзины 5 мин — по сырым `probe_results` (`percentile_cont` успешных),
 * час и сутки — суммы `probe_1h` (с гистограммой для p95). Ресторан пробы — текущий ресторан устройства.
 */
internal class ExposedAvailabilityRepository : AvailabilityRepository {
    override suspend fun buckets(
        target: String,
        plan: BucketPlan,
        restaurantIds: Set<RestaurantId>?,
    ): List<TargetSample> {
        if (restaurantIds != null && restaurantIds.isEmpty()) return emptyList()
        val raw = plan.size.source == AvailabilitySource.RAW
        val args = listOf(
            IntegerColumnType() to plan.size.seconds,
            VarCharColumnType() to target,
            JavaOffsetDateTimeColumnType() to plan.from.toTimestamp(),
            JavaOffsetDateTimeColumnType() to plan.to.toTimestamp(),
        )
        val scope = scopeCondition(restaurantIds, if (raw) "d." else "")
        val sql = (if (raw) RAW_SQL else HOURLY_SQL).replace(SCOPE, scope)
        return query(sql, args) { rs -> if (raw) rawSample(rs) else hourlySample(rs) }
    }

    override suspend fun totals(target: String, window: Window): List<TargetSample> {
        val args = listOf(
            JavaOffsetDateTimeColumnType() to window.from.toTimestamp(),
            VarCharColumnType() to target,
            JavaOffsetDateTimeColumnType() to window.from.toTimestamp(),
            JavaOffsetDateTimeColumnType() to window.to.toTimestamp(),
        )
        return query(TOTALS_SQL, args, ::hourlySample)
    }

    private fun rawSample(rs: ResultSet) = TargetSample(
        restaurantId = RestaurantId(rs.getString(COL_RESTAURANT)),
        ts = rs.getTimestamp(COL_TS).time,
        samples = rs.getLong(COL_SAMPLES),
        ok = rs.getLong(COL_OK),
        p95Ms = rs.getDouble(COL_P95).takeUnless { rs.wasNull() }?.let { Math.round(it) },
    )

    private fun hourlySample(rs: ResultSet) = TargetSample(
        restaurantId = RestaurantId(rs.getString(COL_RESTAURANT)),
        ts = rs.getTimestamp(COL_TS).time,
        samples = rs.getLong(COL_SAMPLES),
        ok = rs.getLong(COL_OK),
        histogram = LatencyHistogram(
            ok = rs.getLong(COL_OK),
            cumulative = LatencyHistogram.BOUNDS.indices.map { rs.getLong(COL_HISTOGRAM + it) },
            maxMs = rs.getLong(COL_MAX).takeUnless { rs.wasNull() },
        ),
    )

    /**
     * Условие области (RV-17): идентификаторы — UUID, перед подстановкой разбираются `UUID.fromString` (в SQL попадает
     * только каноническая запись UUID), поэтому литералы безопасны; `null` — без условия.
     */
    private fun scopeCondition(ids: Set<RestaurantId>?, alias: String): String = ids?.let { set ->
        val literals = set.mapNotNull { runCatching { UUID.fromString(it.value) }.getOrNull() }
            .joinToString(",") { "'$it'" }
        if (literals.isEmpty()) "AND false" else "AND ${alias}restaurant_id IN ($literals)"
    }.orEmpty()

    private companion object {
        const val SCOPE = "/*scope*/"
        const val COL_RESTAURANT = 1
        const val COL_TS = 2
        const val COL_SAMPLES = 3
        const val COL_OK = 4
        const val COL_P95 = 5
        const val COL_MAX = 5
        const val COL_HISTOGRAM = 6

        val RAW_SQL = """
            SELECT d.restaurant_id, time_bucket(make_interval(secs => ?), p.ts) AS b, count(*),
                   count(*) FILTER (WHERE p.ok),
                   percentile_cont(0.95) WITHIN GROUP (ORDER BY p.total_ms) FILTER (WHERE p.ok)
            FROM probe_results p JOIN devices d ON d.id = p.device_id
            WHERE p.target = ? AND p.ts >= ? AND p.ts < ? /*scope*/
            GROUP BY 1, 2
        """.trimIndent()

        val HOURLY_SQL = """
            SELECT restaurant_id, time_bucket(make_interval(secs => ?), bucket) AS b, sum(samples), sum(ok),
                   max(max_ms), sum(le_100), sum(le_250), sum(le_500), sum(le_1000), sum(le_2000), sum(le_5000)
            FROM probe_1h
            WHERE target = ? AND bucket >= ? AND bucket < ? /*scope*/
            GROUP BY 1, 2
        """.trimIndent()

        /** Часы, начавшиеся в окне (начало окна округляется вниз до часа). */
        val TOTALS_SQL = """
            SELECT restaurant_id, ?::timestamptz AS b, sum(samples), sum(ok), max(max_ms),
                   sum(le_100), sum(le_250), sum(le_500), sum(le_1000), sum(le_2000), sum(le_5000)
            FROM probe_1h
            WHERE target = ? AND bucket >= date_trunc('hour', ?::timestamptz) AND bucket < ?
            GROUP BY 1
        """.trimIndent()
    }
}

/** Данные отчётов (FR-BE-55): время online по `device_sessions` и тревоги окна. */
internal class ExposedReportRepository : ReportRepository {
    override suspend fun deviceUptime(window: Window, now: Long): List<DeviceUptime> {
        val end = minOf(window.to, now).toTimestamp()
        val args = listOf(
            JavaOffsetDateTimeColumnType() to end,
            JavaOffsetDateTimeColumnType() to end,
            JavaOffsetDateTimeColumnType() to window.from.toTimestamp(),
            JavaOffsetDateTimeColumnType() to end,
            JavaOffsetDateTimeColumnType() to window.from.toTimestamp(),
            VarCharColumnType() to DeviceStatus.DECOMMISSIONED.code,
            JavaOffsetDateTimeColumnType() to window.to.toTimestamp(),
        )
        return query(UPTIME_SQL, args) { rs ->
            DeviceId.parse(rs.getString(COL_ID))?.let { id ->
                DeviceUptime(
                    deviceId = id,
                    name = rs.getString(COL_NAME),
                    restaurantId = RestaurantId(rs.getString(COL_RESTAURANT)),
                    createdAt = rs.getTimestamp(COL_CREATED).time,
                    onlineMs = rs.getLong(COL_ONLINE),
                )
            }
        }.filterNotNull()
    }

    override suspend fun alertCounts(window: Window): Map<DeviceId, Int> {
        val args = listOf(
            JavaOffsetDateTimeColumnType() to window.from.toTimestamp(),
            JavaOffsetDateTimeColumnType() to window.to.toTimestamp(),
        )
        return query(ALERTS_SQL, args) { rs -> DeviceId.parse(rs.getString(1))?.let { it to rs.getInt(2) } }
            .filterNotNull().toMap()
    }

    private companion object {
        const val COL_ID = 1
        const val COL_NAME = 2
        const val COL_RESTAURANT = 3
        const val COL_CREATED = 4
        const val COL_ONLINE = 5

        /**
         * Пересечение сессий с `[from, min(to, now))`; открытая сессия — до конца. Без сессий — 0 (`greatest`
         * игнорирует NULL, поэтому строки LEFT JOIN без сессии отфильтрованы явно).
         */
        val UPTIME_SQL = """
            SELECT d.id, d.name, d.restaurant_id, d.created_at,
                   coalesce(sum(greatest(0, extract(epoch FROM
                       least(coalesce(s.disconnected_at, ?), ?) - greatest(s.connected_at, ?)) * 1000))
                       FILTER (WHERE s.device_id IS NOT NULL), 0)::bigint
            FROM devices d
            LEFT JOIN device_sessions s ON s.device_id = d.id AND s.connected_at < ?
                 AND (s.disconnected_at IS NULL OR s.disconnected_at > ?)
            WHERE d.status <> ? AND d.created_at < ?
            GROUP BY d.id, d.name, d.restaurant_id, d.created_at
        """.trimIndent()

        val ALERTS_SQL = """
            SELECT device_id, count(*) FROM alerts WHERE opened_at >= ? AND opened_at < ? GROUP BY device_id
        """.trimIndent()
    }
}

private fun <T> query(sql: String, args: List<Pair<IColumnType<*>, Any?>>, row: (ResultSet) -> T): List<T> =
    TransactionManager.current().exec(sql, args) { rs -> buildList { while (rs.next()) add(row(rs)) } }.orEmpty()
