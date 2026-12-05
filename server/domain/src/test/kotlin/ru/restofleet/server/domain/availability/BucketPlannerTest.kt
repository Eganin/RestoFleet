package ru.restofleet.server.domain.availability

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.errorOrNull
import ru.restofleet.shared.kernel.getOrNull

/** Окно и выбор корзины (FR-BE-38; план 5.2, реш. 657): размер, источник, выравнивание, ошибки. */
class BucketPlannerTest {
    private val now = 1_800_000_000_000L

    private data class Case(
        val name: String,
        val spanMs: Long,
        val ageMs: Long,
        val requested: Int?,
        val size: BucketSize?,
        val error: String? = null,
    )

    @Test
    fun `bucket size and source follow the span, the raw retention and the request`() {
        val cases = listOf(
            Case("1 ч", HOUR, 0, null, BucketSize.FIVE_MINUTES),
            // RV-17 (реш. 774): сырые 5-минутные корзины — только для окон ≤ 6 ч (24 ч на 10 000 — ≈ 14 млн проб)
            Case("ровно 6 ч", 6 * HOUR, 0, null, BucketSize.FIVE_MINUTES),
            Case("6 ч + 1 мс", 6 * HOUR + 1, 0, null, BucketSize.HOUR),
            Case("24 ч по умолчанию — часы агрегата", DAY, 0, null, BucketSize.HOUR),
            Case("5 мин за 24 ч — слишком мелко", DAY, 0, 300, null, "bucket:too_fine"),
            Case("сутки 40 сут назад — сырых нет", DAY, 40 * DAY, null, BucketSize.HOUR),
            Case("ровно 30 сут", 30 * DAY, 0, null, BucketSize.HOUR),
            Case("30 сут + 1 мс", 30 * DAY + 1, 0, null, BucketSize.DAY),
            Case("год", 366 * DAY, 0, null, BucketSize.DAY),
            Case("крупнее можно", HOUR, 0, 3_600, BucketSize.HOUR),
            Case("сутки за 24 ч", DAY, 0, 86_400, BucketSize.DAY),
            Case("мельче нельзя", 7 * DAY, 0, 300, null, "bucket:too_fine"),
            Case("5 мин по старым данным", HOUR, 40 * DAY, 300, null, "bucket:too_fine"),
            Case("неизвестный размер", HOUR, 0, 60, null, "bucket:unsupported"),
            Case("часы за год — слишком много корзин", 366 * DAY, 0, 3_600, null, "bucket:too_fine"),
        )

        cases.forEach { c ->
            val to = now - c.ageMs
            val result = BucketPlanner.plan(Window(to - c.spanMs, to), c.requested, now)

            val actual = result.getOrNull()?.size
            val error = (result.errorOrNull() as? ServerError.Validation)?.let { "${it.field}:${it.reason}" }
            assertWithMessage(c.name).that(actual).isEqualTo(c.size)
            assertWithMessage(c.name).that(error).isEqualTo(c.error)
        }
    }

    @Test
    fun `plan aligns the window to bucket boundaries and lists bucket starts`() {
        val from = 1_800_000_123_000L
        val plan = BucketPlanner.plan(Window(from, from + 20 * MINUTE), null, now).getOrNull()!!

        assertThat(plan.from % (5 * MINUTE)).isEqualTo(0)
        assertThat(plan.from).isAtMost(from)
        assertThat(plan.to).isAtLeast(from + 20 * MINUTE)
        assertThat(plan.starts).hasSize(((plan.to - plan.from) / (5 * MINUTE)).toInt())
        assertThat(plan.starts.zipWithNext { a, b -> b - a }.toSet()).containsExactly(5 * MINUTE)
        assertThat(BucketSize.FIVE_MINUTES.source).isEqualTo(AvailabilitySource.RAW)
        assertThat(BucketSize.HOUR.source).isEqualTo(AvailabilitySource.HOURLY)
        assertThat(BucketSize.DAY.source).isEqualTo(AvailabilitySource.HOURLY)
    }

    @Test
    fun `window defaults to the given span before now and rejects bad ranges`() {
        assertThat(Window.resolve(null, null, now, DAY)).isEqualTo(Outcome.Success(Window(now - DAY, now)))
        assertThat(Window.resolve(now - 2 * DAY, null, now, DAY)).isEqualTo(Outcome.Success(Window(now - 2 * DAY, now)))
        assertThat(Window.resolve(null, 10 * DAY, now, DAY)).isEqualTo(Outcome.Success(Window(9 * DAY, 10 * DAY)))
        assertThat(Window.resolve(10, 10, now, DAY).errorOrNull())
            .isEqualTo(ServerError.Validation("to", "before_from"))
        assertThat(Window.resolve(now - 367 * DAY, now, now, DAY).errorOrNull())
            .isEqualTo(ServerError.Validation("from", "range_too_long"))
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
