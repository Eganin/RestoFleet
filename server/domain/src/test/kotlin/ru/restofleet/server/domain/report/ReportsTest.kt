package ru.restofleet.server.domain.report

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.alert.Alert
import ru.restofleet.server.domain.alert.AlertState
import ru.restofleet.server.domain.alert.AlertSubject
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.fake.FakeProbe
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.incident.Incident
import ru.restofleet.server.domain.incident.IncidentEvidence
import ru.restofleet.server.domain.incident.IncidentKind
import ru.restofleet.server.domain.incident.IncidentThresholds
import ru.restofleet.server.domain.presence.DeviceSession
import ru.restofleet.server.domain.report.usecase.BuildBackendReport
import ru.restofleet.server.domain.report.usecase.BuildProblemDevicesReport
import ru.restofleet.server.domain.report.usecase.BuildRestaurantsReport
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.errorOrNull
import ru.restofleet.shared.kernel.getOrNull

/** Отчёты (FR-BE-55; план 5.3): доступность ресторанов, проблемные устройства, бэкенд; окно и область. */
class ReportsTest {
    private val world = World().apply { clock.now = NOW }
    private val first = world.restaurant("r-1", "MSK-001")
    private val second = world.restaurant("r-2", "MSK-002")
    private val from = NOW - DAY
    private val query = ReportQuery(from, NOW)

    private val restaurantsReport =
        BuildRestaurantsReport(world.restaurants, world.reports, world.availability, world.tx, world.clock)
    private val problemDevices = BuildProblemDevicesReport(world.restaurants, world.reports, world.tx, world.clock)
    private val backend =
        BuildBackendReport(world.restaurants, world.availability, world.incidents, world.tx, world.clock)

    @Test
    fun `restaurant availability is the online share of active devices and the api success share`() = runTest {
        world.device("d-1", "r-1", createdAt = 0)
        world.device("d-2", "r-1", createdAt = NOW - DAY / 2)
        world.device("d-3", "r-1", status = DeviceStatus.DECOMMISSIONED, createdAt = 0)
        sessions(
            DeviceSession(World.deviceId("d-1"), "c-1", from - HOUR, from + 6 * HOUR, "lwt"),
            DeviceSession(World.deviceId("d-1"), "c-2", NOW - 6 * HOUR, null, null),
            DeviceSession(World.deviceId("d-2"), "c-3", NOW - DAY / 2, NOW - DAY / 4, "stop"),
        )
        probes(first.id, from + HOUR, ok = 9, down = 1)

        val report = restaurantsReport(query, RestaurantScope.All).getOrNull()!!

        assertThat(report.window).isEqualTo(Window(from, NOW))
        assertThat(report.rows.map { it.restaurant.code }).containsExactly("MSK-001", "MSK-002").inOrder()
        val row = report.rows[0]
        assertThat(row.devices).isEqualTo(2)
        assertThat(row.deviceOnlineRatio).isWithin(1e-9).of((12.0 + 6) / (24 + 12))
        assertThat(row.backendUpRatio).isEqualTo(0.9)
        assertThat(report.rows[1]).isEqualTo(RestaurantAvailabilityRow(second, 0, null, null))
    }

    @Test
    fun `problem devices are ranked by alerts then offline minutes and quiet devices are skipped`() = runTest {
        world.device("d-1", "r-1", createdAt = 0)
        world.device("d-2", "r-1", createdAt = 0)
        world.device("d-3", "r-2", createdAt = 0)
        world.device("d-4", "r-2", createdAt = 0)
        sessions(
            DeviceSession(World.deviceId("d-1"), "c-1", from, null, null),
            DeviceSession(World.deviceId("d-2"), "c-2", from, NOW - HOUR, "lwt"),
            DeviceSession(World.deviceId("d-3"), "c-3", from + 12 * HOUR, null, null),
            DeviceSession(World.deviceId("d-4"), "c-4", from, null, null),
        )
        alerts("d-1" to from + HOUR, "d-1" to from + 2 * HOUR, "d-2" to from + HOUR, "d-1" to from - HOUR)

        val report = problemDevices(query, RestaurantScope.All).getOrNull()!!

        assertThat(report.rows.map { it.deviceId.value to (it.alerts to it.offlineMin) }).containsExactly(
            "d-1" to (2 to 0L),
            "d-2" to (1 to 60L),
            "d-3" to (0 to 720L),
        ).inOrder()
        assertThat(report.rows[0].restaurant).isEqualTo(first)
    }

    @Test
    fun `problem devices keep at most the top 20`() = runTest {
        repeat(25) { i -> world.device("d-$i", "r-1", createdAt = 0) }

        val report = problemDevices(query, RestaurantScope.All).getOrNull()!!

        assertThat(report.rows).hasSize(BuildProblemDevicesReport.TOP)
        assertThat(report.rows.all { it.offlineMin == 24 * 60L }).isTrue()
    }

    @Test
    fun `backend report gives api availability, p95 and incidents by kind per restaurant`() = runTest {
        probes(first.id, from + HOUR, ok = 20, down = 0, ms = 300)
        world.seed { s ->
            s.copy(
                incidents = listOf(
                    incident("a", IncidentKind.BACKEND_LOCAL, listOf(first.id), from + HOUR),
                    incident("b", IncidentKind.BACKEND_GLOBAL, listOf(first.id, second.id), from + 2 * HOUR),
                    incident("c", IncidentKind.BACKEND_LOCAL, listOf(first.id), from + 3 * HOUR, target = "kds"),
                    incident("old", IncidentKind.BACKEND_LOCAL, listOf(first.id), from - 3 * HOUR, from - HOUR),
                ).associateBy { it.id },
            )
        }

        val rows = backend(query, RestaurantScope.All).getOrNull()!!.rows

        assertThat(rows[0]).isEqualTo(
            BackendRow(first, 1.0, 300, mapOf(IncidentKind.BACKEND_LOCAL to 2, IncidentKind.BACKEND_GLOBAL to 1)),
        )
        assertThat(rows[1]).isEqualTo(BackendRow(second, null, null, mapOf(IncidentKind.BACKEND_GLOBAL to 1)))
    }

    @Test
    fun `reports respect the observer scope, the restaurant filter and the window`() = runTest {
        val observer = RestaurantScope.Only(setOf(second.id))

        val own = backend(ReportQuery(), observer).getOrNull()!!
        val filtered = restaurantsReport(ReportQuery(restaurant = first.id), RestaurantScope.All).getOrNull()!!
        val foreign = problemDevices(ReportQuery(restaurant = first.id), observer).errorOrNull()
        val reversed = backend(ReportQuery(NOW, from), RestaurantScope.All).errorOrNull()

        assertThat(own.rows.map { it.restaurant.id }).containsExactly(second.id)
        assertThat(own.window).isEqualTo(Window(NOW - ReportQuery.DEFAULT_SPAN_MS, NOW))
        assertThat(filtered.rows.map { it.restaurant.id }).containsExactly(first.id)
        assertThat(foreign).isEqualTo(ServerError.NotFound("restaurant", "r-1"))
        assertThat(reversed).isEqualTo(ServerError.Validation("to", "before_from"))
    }

    private fun sessions(vararg list: DeviceSession) = world.seed { it.copy(sessions = it.sessions + list) }

    private fun alerts(vararg opened: Pair<String, Long>) = world.seed { s ->
        s.copy(
            alerts = s.alerts + opened.mapIndexed { i, (device, at) ->
                val alert = Alert(
                    "a-$i", AlertSubject(RuleId.R01, World.deviceId(device)), RestaurantId("r-1"), AlertState.OPEN, at,
                )
                alert.id to alert
            },
        )
    }

    private fun probes(restaurant: RestaurantId, ts: Long, ok: Int, down: Int, ms: Long = 200) = world.seed { s ->
        val rows = List(ok) { FakeProbe(restaurant, "api", ts + it, true, ms) } +
            List(down) { FakeProbe(restaurant, "api", ts + ok + it, false, 10_000) }
        s.copy(probeSamples = s.probeSamples + rows)
    }

    private fun incident(
        id: String,
        kind: IncidentKind,
        restaurants: List<RestaurantId>,
        startedAt: Long,
        resolvedAt: Long? = null,
        target: String = "api",
    ) = Incident(
        id = id, kind = kind, target = target, restaurants = restaurants, startedAt = startedAt,
        evidence = IncidentEvidence(startedAt, emptyList(), 0, IncidentThresholds(50, 3, 12)), resolvedAt = resolvedAt,
    )

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
