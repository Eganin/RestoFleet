package ru.restofleet.console.feature.availability.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

class AvailabilityDomainTest {
    private fun bucket(ts: Long, ratio: Double?, p95: Long? = null, samples: Int = 10) = AvailabilityBucket(ts, ratio, p95, samples)

    private fun row(id: String, buckets: List<AvailabilityBucket>, incidents: List<AvailabilityIncident> = emptyList()) =
        RestaurantAvailability(id, "C-$id", "R$id", buckets, incidents)

    @Test
    fun `ratio to level table`() {
        val rows = listOf(
            null to AvailabilityLevel.NoData,
            1.0 to AvailabilityLevel.Excellent,
            0.99 to AvailabilityLevel.Excellent,
            0.9899 to AvailabilityLevel.Good,
            0.95 to AvailabilityLevel.Good,
            0.9499 to AvailabilityLevel.Degraded,
            0.80 to AvailabilityLevel.Degraded,
            0.7999 to AvailabilityLevel.Bad,
            0.0 to AvailabilityLevel.Bad,
        )
        rows.forEach { (ratio, level) -> assertThat(AvailabilityAnalysis.level(ratio)).isEqualTo(level) }
    }

    @Test
    fun `summary weights the ratio by samples and counts each incident once`() {
        val shared = AvailabilityIncident("i1", "outage", 1_000, 61_000)
        val local = AvailabilityIncident("i2", "degradation", 100_000, null)
        val map = AvailabilityMap(
            AvailabilityTarget.Api, 0, 300_000, 3_600,
            listOf(
                row("1", listOf(bucket(0, 1.0, 300, 90), bucket(1, 0.5, 2_100, 10), bucket(2, null, null, 0)), listOf(shared, local)),
                row("2", listOf(bucket(0, 0.9, 400, 100)), listOf(shared)),
            ),
        )

        val s = AvailabilityAnalysis.summary(map, now = 220_000)

        assertThat(s.upRatio).isWithin(1e-9).of((1.0 * 90 + 0.5 * 10 + 0.9 * 100) / 200)
        assertThat(s.worstP95Ms).isEqualTo(2_100)
        assertThat(s.incidents).isEqualTo(2)
        assertThat(s.downtimeMin).isEqualTo((60_000L + 120_000L) / 60_000L)
    }

    @Test
    fun `summary of an empty map has no ratio`() {
        val s = AvailabilityAnalysis.summary(AvailabilityMap(AvailabilityTarget.Kds, 0, 1, 60, emptyList()), 0)
        assertThat(s).isEqualTo(AvailabilitySummary(null, null, 0, 0))
        val noSamples = AvailabilityMap(AvailabilityTarget.Kds, 0, 1, 60, listOf(row("1", listOf(bucket(0, 1.0, null, 0)))))
        assertThat(AvailabilityAnalysis.summary(noSamples, 0).upRatio).isNull()
    }

    @Test
    fun `incidents of a bucket and bands of a row`() {
        val r = row(
            "1", emptyList(),
            listOf(AvailabilityIncident("a", "outage", 50, 150), AvailabilityIncident("b", "outage", 400, null), AvailabilityIncident("c", "x", 900, 950)),
        )
        val b = bucket(100, 0.5)

        assertThat(AvailabilityAnalysis.incidentsIn(r, b, 100, now = 500).map { it.id }).containsExactly("a")
        assertThat(AvailabilityAnalysis.incidentsIn(r, bucket(400, 0.5), 100, now = 500).map { it.id }).containsExactly("b")
        assertThat(AvailabilityAnalysis.incidentsIn(r, bucket(600, 0.5), 100, now = 500)).isEmpty()

        val bands = AvailabilityAnalysis.incidentBands(r, from = 0, to = 1_000, now = 500)
        assertThat(bands).hasSize(3)
        assertThat(bands[0]).isEqualTo(0.05..0.15)
        assertThat(bands[1]).isEqualTo(0.4..0.5)
        assertThat(AvailabilityAnalysis.incidentBands(r, 100, 100, 0)).isEmpty()
        assertThat(AvailabilityAnalysis.incidentBands(r.copy(incidents = listOf(AvailabilityIncident("z", "x", 2_000, 2_100))), 0, 1_000, 0)).isEmpty()
    }

    @Test
    fun `periods and targets`() {
        assertThat(AvailabilityPeriod.entries.map { it.title }).containsExactly("24 ч", "7 сут", "30 сут").inOrder()
        AvailabilityPeriod.entries.forEach {
            val columns = it.spanMs / (it.bucketSec * 1_000L)
            // сервер принимает корзины 5 мин, 1 ч и 1 сут (реш. 657) и не больше 2000 корзин
            assertThat(it.bucketSec).isIn(listOf(300, 3_600, 86_400))
            assertThat(columns).isAtMost(2_000L)
        }
        assertThat(AvailabilityTarget.entries.map { it.wire }).containsExactly("api", "kds", "ref", "gateway").inOrder()
        assertThat(AvailabilityMap(AvailabilityTarget.Api, 0, 1, 3_600, emptyList()).bucketMs).isEqualTo(3_600_000L)
    }

    @Test
    fun `load asks for a window that ends now`() = runTest {
        var asked: List<Any?>? = null
        val repo = object : AvailabilityRepository {
            override suspend fun load(target: AvailabilityTarget, from: Long, to: Long, bucketSec: Int, restaurantId: String?):
                Outcome<AvailabilityMap, ConsoleError> {
                asked = listOf(target, from, to, bucketSec, restaurantId)
                return Outcome.Success(AvailabilityMap(target, from, to, bucketSec, emptyList()))
            }
        }

        LoadAvailability(repo, Clock { 1_000_000_000L })(AvailabilityTarget.Kds, AvailabilityPeriod.Week, "r1")

        assertThat(asked).containsExactly(AvailabilityTarget.Kds, 1_000_000_000L - 7 * 86_400_000L, 1_000_000_000L, 3_600, "r1").inOrder()
        val failing = object : AvailabilityRepository {
            override suspend fun load(target: AvailabilityTarget, from: Long, to: Long, bucketSec: Int, restaurantId: String?):
                Outcome<AvailabilityMap, ConsoleError> = Outcome.Failure(ConsoleError.Network)
        }
        assertThat(LoadAvailability(failing, Clock { 0L })(AvailabilityTarget.Api, AvailabilityPeriod.Day)).isEqualTo(Outcome.Failure(ConsoleError.Network))
    }
}
