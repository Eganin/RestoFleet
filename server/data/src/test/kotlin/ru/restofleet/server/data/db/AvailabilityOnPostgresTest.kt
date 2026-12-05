package ru.restofleet.server.data.db

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import ru.restofleet.server.data.support.Samples
import ru.restofleet.server.data.support.Samples.T0
import ru.restofleet.server.data.support.TestClock
import ru.restofleet.server.data.support.TestDatabase
import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.availability.AvailabilityBucket
import ru.restofleet.server.domain.availability.AvailabilityQuery
import ru.restofleet.server.domain.availability.BucketPlan
import ru.restofleet.server.domain.availability.BucketSize
import ru.restofleet.server.domain.availability.TargetSample
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.availability.usecase.GetAvailability
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.shared.kernel.getOrNull

/**
 * Доступность и данные отчётов на TimescaleDB (ДМ5, план 5.2–5.3): синтетические пробы с известными up/down дают
 * ожидаемые доли и p95 из сырых данных, `probe_1h` и суточных сумм; время online — по пересечению сессий с окном.
 */
internal class AvailabilityOnPostgresTest : PostgresTest() {
    private val availability = ExposedAvailabilityRepository()
    private val reports = ExposedReportRepository()
    private lateinit var first: Restaurant
    private lateinit var second: Restaurant
    private lateinit var a1: Device
    private lateinit var a2: Device
    private lateinit var b1: Device

    /** После очистки базы в [PostgresTest.cleanDatabase]. */
    @Before
    fun givenFleet() {
        first = givenRestaurant("AV-1")
        second = givenRestaurant("AV-2")
        a1 = givenDevice(first)
        a2 = givenDevice(first)
        b1 = givenDevice(second)
    }

    @Test
    fun `5-minute buckets come from raw probes with exact p95 of successes`() {
        givenProbes()

        val rows = tx { availability.buckets("api", BucketPlan(BucketSize.FIVE_MINUTES, H, H + 15 * MINUTE)) }

        assertThat(rows.map { it.copy(histogram = null) }).containsExactly(
            TargetSample(first.id, H, 3, 2, p95Ms = 290),
            TargetSample(first.id, H + 5 * MINUTE, 1, 1, p95Ms = 200),
            TargetSample(second.id, H, 2, 0, p95Ms = null),
        )
        // RV-17 (реш. 774): область — фильтр в SQL
        val plan = BucketPlan(BucketSize.FIVE_MINUTES, H, H + 15 * MINUTE)
        assertThat(tx { availability.buckets("api", plan, setOf(second.id)) }.map { it.restaurantId })
            .containsExactly(second.id)
        assertThat(tx { availability.buckets("api", plan, emptySet()) }).isEmpty()
        val hourly = BucketPlan(BucketSize.HOUR, H, H + 2 * HOUR)
        assertThat(tx { availability.buckets("api", hourly, setOf(first.id)) }.map { it.restaurantId }.distinct())
            .containsExactly(first.id)
    }

    @Test
    fun `hourly and daily buckets come from probe_1h with a histogram p95`() {
        givenProbes()

        val hours = tx { availability.buckets("api", BucketPlan(BucketSize.HOUR, H, H + 2 * HOUR)) }
            .filter { it.restaurantId == first.id }.sortedBy { it.ts }
        val dayStart = Math.floorDiv(H, DAY) * DAY
        val days = tx { availability.buckets("api", BucketPlan(BucketSize.DAY, dayStart, dayStart + DAY)) }

        assertThat(hours.map { Triple(it.ts, it.samples to it.ok, it.p95) }).containsExactly(
            Triple(H, 4L to 3L, 300L),
            Triple(H + HOUR, 1L to 1L, 900L),
        ).inOrder()
        assertThat(days.associate { it.restaurantId to (it.samples to it.ok) })
            .containsExactly(first.id, 5L to 4L, second.id, 2L to 0L)
        assertThat(days.single { it.restaurantId == first.id }.ts).isEqualTo(dayStart)
    }

    @Test
    fun `totals sum the hours started in the window`() {
        givenProbes()

        val totals = tx { availability.totals("api", Window(H + 30 * MINUTE, H + 2 * HOUR)) }

        assertThat(totals.associate { it.restaurantId to Triple(it.samples, it.ok, it.p95) }).containsExactly(
            first.id, Triple(5L, 4L, 900L),
            second.id, Triple(2L, 0L, null),
        )
        assertThat(tx { availability.totals("api", Window(H + 3 * HOUR, H + 4 * HOUR)) }).isEmpty()
    }

    @Test
    fun `GetAvailability on synthetic data gives the expected shares and null for empty buckets`() {
        givenProbes()
        val useCase = GetAvailability(
            restaurants, availability, ExposedIncidentRepository(), TestDatabase.tx, TestClock(H + HOUR),
        )

        val result = runBlocking {
            useCase(AvailabilityQuery("api", H, H + 15 * MINUTE), RestaurantScope.Only(setOf(first.id, second.id)))
        }.getOrNull()!!

        assertThat(result.restaurants.map { it.restaurant.code }).containsExactly("AV-1", "AV-2").inOrder()
        assertThat(result.restaurants[0].buckets).containsExactly(
            AvailabilityBucket(H, 2.0 / 3, 290, 3),
            AvailabilityBucket(H + 5 * MINUTE, 1.0, 200, 1),
            AvailabilityBucket(H + 10 * MINUTE, null, null, 0),
        ).inOrder()
        assertThat(result.restaurants[1].buckets.first()).isEqualTo(AvailabilityBucket(H, 0.0, null, 2))
    }

    @Test
    fun `uptime is the overlap of sessions with the window, decommissioned and future devices are skipped`() {
        val retired = givenDevice(second) { Samples.device(it, status = DeviceStatus.DECOMMISSIONED) }
        val future = givenDevice(second) { Samples.device(it, createdAt = H + 3 * HOUR) }
        exec(
            "INSERT INTO device_sessions (device_id, conn_id, connected_at, disconnected_at) VALUES " +
                "('${a1.id.value}', 'c-1', ${ts(H - HOUR)}, ${ts(H + 30 * MINUTE)}), " +
                "('${a1.id.value}', 'c-2', ${ts(H + 90 * MINUTE)}, NULL), " +
                "('${a2.id.value}', 'c-3', ${ts(H - 3 * HOUR)}, ${ts(H - 2 * HOUR)}), " +
                "('${retired.id.value}', 'c-4', ${ts(H)}, NULL), " +
                "('${future.id.value}', 'c-5', ${ts(H)}, NULL)",
        )

        val uptime = tx { reports.deviceUptime(Window(H, H + 2 * HOUR), now = H + 2 * HOUR) }

        assertThat(uptime.associate { it.deviceId to it.onlineMs }).containsExactly(
            a1.id, 60 * MINUTE,
            a2.id, 0L,
            b1.id, 0L,
        )
        assertThat(uptime.single { it.deviceId == a1.id }.restaurantId).isEqualTo(first.id)
        assertThat(uptime.single { it.deviceId == a1.id }.createdAt).isEqualTo(T0)
    }

    @Test
    fun `alert counts include only alerts opened in the window`() {
        alert(a1, H + MINUTE, "R-01")
        alert(a1, H + 2 * MINUTE, "R-02")
        alert(a2, H - MINUTE, "R-01")
        alert(b1, H + 2 * HOUR, "R-01")

        val counts = tx { reports.alertCounts(Window(H, H + 2 * HOUR)) }

        assertThat(counts).containsExactly(a1.id, 2)
    }

    private fun givenProbes() {
        exec(
            "INSERT INTO probe_results (device_id, ts, target, ok, total_ms) VALUES " +
                probe(a1, H + MINUTE, true, 100) + ", " + probe(a1, H + 2 * MINUTE, true, 300) + ", " +
                probe(a1, H + 3 * MINUTE, false, 10_000) + ", " + probe(a2, H + 6 * MINUTE, true, 200) + ", " +
                probe(a2, H + 70 * MINUTE, true, 900) + ", " +
                probe(b1, H + MINUTE, false, 10_000) + ", " + probe(b1, H + 2 * MINUTE, false, 10_000) + ", " +
                probe(a1, H + MINUTE, true, 50, target = "kds"),
        )
    }

    private fun probe(device: Device, at: Long, ok: Boolean, ms: Long, target: String = "api") =
        "('${device.id.value}', ${ts(at)}, '$target', $ok, $ms)"

    private fun alert(device: Device, at: Long, rule: String) {
        val restaurant: Restaurant = if (device.restaurantId == first.id) first else second
        exec(
            "INSERT INTO alerts (id, rule_id, severity, state, device_id, restaurant_id, opened_at) VALUES " +
                "('${Samples.uuid()}', '$rule', 'warning', 'open', '${device.id.value}', " +
                "'${restaurant.id.value}', ${ts(at)})",
        )
    }

    private fun ts(ms: Long) = "to_timestamp($ms / 1000.0)"

    private fun exec(sql: String) = TestDatabase.dataSource.connection.use { c ->
        c.createStatement().use { it.execute(sql) }
        c.commit()
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val H = T0
    }
}
