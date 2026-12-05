package ru.restofleet.server.domain.availability

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.availability.usecase.GetAvailability
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.fake.FakeProbe
import ru.restofleet.server.domain.fake.World
import ru.restofleet.server.domain.incident.Incident
import ru.restofleet.server.domain.incident.IncidentEvidence
import ru.restofleet.server.domain.incident.IncidentKind
import ru.restofleet.server.domain.incident.IncidentThresholds
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.errorOrNull
import ru.restofleet.shared.kernel.getOrNull

/** `GET /availability` (FR-BE-38, CN-11; план 5.2): рестораны × корзины, пустые — `null`, инциденты, область. */
class GetAvailabilityTest {
    private val world = World().apply { clock.now = NOW }
    private val first = world.restaurant("r-1", "MSK-001")
    private val second = world.restaurant("r-2", "MSK-002")
    private val useCase = GetAvailability(world.restaurants, world.availability, world.incidents, world.tx, world.clock)

    @Test
    fun `last hour in 5-minute raw buckets - known ups and downs give ratios, empty buckets stay null`() = runTest {
        val from = NOW - HOUR
        probes(first.id, from + MINUTE, ok = 3, down = 1, ms = 200)
        probes(first.id, from + 12 * MINUTE, ok = 2, down = 0, ms = 400)
        probes(second.id, from + MINUTE, ok = 0, down = 2, ms = 0)
        probes(first.id, from + MINUTE, ok = 5, down = 0, ms = 100, target = "kds")

        val result = useCase(AvailabilityQuery("api", from, NOW), RestaurantScope.All).getOrNull()!!

        assertThat(result.plan.size).isEqualTo(BucketSize.FIVE_MINUTES)
        assertThat(result.restaurants.map { it.restaurant.code }).containsExactly("MSK-001", "MSK-002").inOrder()
        val firstBuckets = result.restaurants[0].buckets
        assertThat(firstBuckets).hasSize(12)
        assertThat(firstBuckets[0]).isEqualTo(AvailabilityBucket(from, 0.75, 200, 4))
        assertThat(firstBuckets[1]).isEqualTo(AvailabilityBucket(from + 5 * MINUTE, null, null, 0))
        assertThat(firstBuckets[2]).isEqualTo(AvailabilityBucket(from + 10 * MINUTE, 1.0, 400, 2))
        assertThat(result.restaurants[1].buckets[0]).isEqualTo(AvailabilityBucket(from, 0.0, null, 2))
    }

    @Test
    fun `a week comes from hourly aggregates with p95 from the histogram`() = runTest {
        val from = NOW - 7 * DAY
        probes(first.id, from + 2 * HOUR, ok = 19, down = 1, ms = 300)
        probes(first.id, from + 2 * HOUR + MINUTE, ok = 1, down = 0, ms = 3_000)

        val result = useCase(AvailabilityQuery("api", from, NOW), RestaurantScope.All).getOrNull()!!

        assertThat(result.plan.size).isEqualTo(BucketSize.HOUR)
        val bucket = result.restaurants[0].buckets.single { it.samples > 0 }
        assertThat(bucket).isEqualTo(AvailabilityBucket(from + 2 * HOUR, 20.0 / 21, 500, 21))
        assertThat(result.restaurants[0].buckets).hasSize(7 * 24)
    }

    @Test
    fun `incidents of the target overlapping the window are attached to their restaurants`() = runTest {
        world.seed { s ->
            s.copy(
                incidents = listOf(
                    incident("in-window", listOf(first.id, second.id), NOW - 30 * MINUTE, null),
                    incident("closed-before", listOf(first.id), NOW - 3 * HOUR, NOW - 2 * HOUR),
                    incident("other-target", listOf(first.id), NOW - 10 * MINUTE, null, target = "kds"),
                    incident("started-before", listOf(second.id), NOW - 2 * HOUR, NOW - 50 * MINUTE),
                ).associateBy { it.id },
            )
        }

        val result = useCase(AvailabilityQuery("api", NOW - HOUR, NOW), RestaurantScope.All).getOrNull()!!

        assertThat(result.restaurants[0].incidents.map { it.id }).containsExactly("in-window")
        assertThat(result.restaurants[1].incidents.map { it.id }).containsExactly("started-before", "in-window")
            .inOrder()
    }

    @Test
    fun `observer sees only own restaurants, a foreign or unknown restaurant filter is not found`() = runTest {
        val observer = RestaurantScope.Only(setOf(second.id))

        val all = useCase(AvailabilityQuery("api"), observer).getOrNull()!!
        // RV-17 (реш. 774): репозиторию передаются только видимые рестораны — фильтр в SQL
        assertThat(world.availability.lastRestaurantIds).containsExactly(second.id)
        val own = useCase(AvailabilityQuery("api", restaurant = second.id), observer).getOrNull()!!
        val foreign = useCase(AvailabilityQuery("api", restaurant = first.id), observer).errorOrNull()
        val unknown = useCase(AvailabilityQuery("api", restaurant = RestaurantId("r-x")), RestaurantScope.All)

        assertThat(all.restaurants.map { it.restaurant.id }).containsExactly(second.id)
        assertThat(all.plan.to - all.plan.from).isAtLeast(DAY)
        assertThat(own.restaurants.map { it.restaurant.id }).containsExactly(second.id)
        assertThat(foreign).isEqualTo(ServerError.NotFound("restaurant", "r-1"))
        assertThat(unknown.errorOrNull()).isEqualTo(ServerError.NotFound("restaurant", "r-x"))
    }

    @Test
    fun `target is required and bounded, bad windows are rejected`() = runTest {
        assertThat(useCase(AvailabilityQuery(" "), RestaurantScope.All).errorOrNull())
            .isEqualTo(ServerError.Validation("target", "required"))
        assertThat(useCase(AvailabilityQuery("x".repeat(65)), RestaurantScope.All).errorOrNull())
            .isEqualTo(ServerError.Validation("target", "too_long"))
        assertThat(useCase(AvailabilityQuery("api", NOW, NOW - 1), RestaurantScope.All).errorOrNull())
            .isEqualTo(ServerError.Validation("to", "before_from"))
        assertThat(useCase(AvailabilityQuery("api", bucketSec = 60), RestaurantScope.All).errorOrNull())
            .isEqualTo(ServerError.Validation("bucket", "unsupported"))
    }

    private fun probes(restaurant: RestaurantId, ts: Long, ok: Int, down: Int, ms: Long, target: String = "api") =
        world.seed { s ->
            val rows = List(ok) { FakeProbe(restaurant, target, ts + it, true, ms) } +
                List(down) { FakeProbe(restaurant, target, ts + ok + it, false, 10_000) }
            s.copy(probeSamples = s.probeSamples + rows)
        }

    private fun incident(id: String, restaurants: List<RestaurantId>, from: Long, to: Long?, target: String = "api") =
        Incident(
            id = id, kind = IncidentKind.BACKEND_LOCAL, target = target, restaurants = restaurants, startedAt = from,
            evidence = IncidentEvidence(from, emptyList(), 0, IncidentThresholds(50, 3, 12)), resolvedAt = to,
        )

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
