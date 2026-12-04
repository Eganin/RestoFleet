package ru.restofleet.console.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class LocalTimeTest {
    @Test
    fun `bucket to label table`() {
        // 2026-12-05 11:00:00 UTC
        val ts = 1_796_468_400_000L
        val rows = listOf(
            Triple(0, "11:00", "05.12"),
            Triple(180, "14:00", "05.12"),
            Triple(780, "00:00", "06.12"),
            Triple(-660, "00:00", "05.12"),
            Triple(-720, "23:00", "04.12"),
        )
        rows.forEach { (offset, hhmm, dayMonth) ->
            assertThat(LocalTime.hhmm(ts, offset)).isEqualTo(hhmm)
            assertThat(LocalTime.dayMonth(ts, offset)).isEqualTo(dayMonth)
        }
        assertThat(LocalTime.dayMonth(0, 0)).isEqualTo("01.01")
        assertThat(LocalTime.dayMonth(1_709_164_800_000L, 0)).isEqualTo("29.02") // 2024-02-29, високосный год
        assertThat(LocalTime.dayMonth(1_709_251_200_000L, 0)).isEqualTo("01.03")
    }

    @Test
    fun `percent has one decimal digit`() {
        assertThat(Percent.format(0.9921)).isEqualTo("99.2 %")
        assertThat(Percent.format(1.0)).isEqualTo("100.0 %")
        assertThat(Percent.format(0.0)).isEqualTo("0.0 %")
        assertThat(Percent.format(0.8222)).isEqualTo("82.2 %")
    }

    @Test
    fun `iso date and date with time`() {
        val ts = 1_796_468_400_000L // 2026-12-05 11:00 UTC
        assertThat(LocalTime.isoDate(ts, 0)).isEqualTo("2026-12-05")
        assertThat(LocalTime.isoDate(ts, 780)).isEqualTo("2026-12-06")
        assertThat(LocalTime.isoDate(1_709_164_800_000L, 0)).isEqualTo("2024-02-29")
        assertThat(LocalTime.isoDate(0, 0)).isEqualTo("1970-01-01")
        assertThat(LocalTime.dayMonthTime(ts, 180)).isEqualTo("05.12 14:00")
    }
}
