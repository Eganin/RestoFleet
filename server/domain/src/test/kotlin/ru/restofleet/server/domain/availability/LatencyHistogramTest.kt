package ru.restofleet.server.domain.availability

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import ru.restofleet.server.domain.restaurant.RestaurantId

/** p95 по гистограмме `probe_1h` (реш. 621, 657): верхняя граница корзины, точность ± корзина. */
class LatencyHistogramTest {

    @Test
    fun `p95 is the bound of the first bucket covering 95 percent of successes`() {
        val cases = listOf(
            // ok, ≤100, ≤250, ≤500, ≤1000, ≤2000, ≤5000, max → p95
            Triple(100L, listOf(95L, 100, 100, 100, 100, 100), 90L) to 90L,
            Triple(100L, listOf(94L, 100, 100, 100, 100, 100), 240L) to 240L,
            Triple(100L, listOf(10L, 20, 30, 95, 100, 100), 1_900L) to 1_000L,
            Triple(20L, listOf(0L, 0, 0, 0, 18, 19), 7_000L) to 5_000L,
            Triple(100L, listOf(0L, 0, 0, 0, 0, 94), 12_000L) to 12_000L,
            Triple(1L, listOf(0L, 1, 1, 1, 1, 1), 120L) to 120L,
        )

        cases.forEach { (input, expected) ->
            val (ok, cumulative, max) = input
            assertWithMessage("$input").that(LatencyHistogram(ok, cumulative, max).p95()).isEqualTo(expected)
        }
    }

    @Test
    fun `no successes give no p95, histograms add up`() {
        val a = LatencyHistogram(2, listOf(1, 1, 2, 2, 2, 2), 300)
        val b = LatencyHistogram(1, listOf(0, 0, 0, 0, 1, 1), 1_500)

        assertThat(LatencyHistogram.EMPTY.p95()).isNull()
        assertThat(a + b).isEqualTo(LatencyHistogram(3, listOf(1, 1, 2, 2, 3, 3), 1_500))
        assertThat(LatencyHistogram.EMPTY + a).isEqualTo(a)
    }

    @Test
    fun `sample gives up ratio and prefers the exact p95 over the histogram`() {
        val r = RestaurantId("r-1")
        val histogram = LatencyHistogram(3, listOf(3, 3, 3, 3, 3, 3), 80)

        assertThat(TargetSample(r, 0, 4, 3, p95Ms = 70).upRatio).isEqualTo(0.75)
        assertThat(TargetSample(r, 0, 4, 3, p95Ms = 70, histogram = histogram).p95).isEqualTo(70)
        assertThat(TargetSample(r, 0, 4, 3, histogram = histogram).p95).isEqualTo(80)
        assertThat(TargetSample(r, 0, 0, 0).upRatio).isNull()
        assertThat(TargetSample(r, 0, 0, 0).p95).isNull()
    }
}
