package ru.restofleet.agent.data.schedule

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import ru.restofleet.agent.domain.port.LocalMoment
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.shadow.WeekDay
import java.time.ZoneId
import java.time.ZonedDateTime

class JavaTimeLocalTimeSourceTest {
    // Пятница 2026-12-04 23:30 UTC
    private val now = ZonedDateTime.of(2026, 12, 4, 23, 30, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
    private val source = JavaTimeLocalTimeSource(Clock { now }) { ZoneId.of("UTC") }

    @Test
    fun restaurantZoneShiftsDayAndMinute() {
        // Москва UTC+3: суббота 02:30
        assertThat(source.now("Europe/Moscow")).isEqualTo(LocalMoment(WeekDay.SAT, 150))
    }

    @Test
    fun withoutZoneTheDeviceZoneIsUsed() {
        assertThat(source.now(null)).isEqualTo(LocalMoment(WeekDay.FRI, 23 * 60 + 30))
    }

    @Test
    fun unknownOrMalformedZoneIsNull() {
        assertThat(source.now("Mars/Olympus")).isNull()
        assertThat(source.now("not a zone !")).isNull()
        assertThat(source.now("")).isNull()
    }
}
