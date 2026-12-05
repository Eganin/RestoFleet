package ru.restofleet.agent.data.schedule

import ru.restofleet.agent.domain.port.LocalMoment
import ru.restofleet.agent.domain.port.LocalTimeSource
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.shadow.WeekDay
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

/** Местное время по java.time (API 26+): пояс ресторана из `desired.timezone`, без него — пояс устройства. */
class JavaTimeLocalTimeSource(
    private val clock: Clock,
    private val deviceZone: () -> ZoneId = ZoneId::systemDefault,
) : LocalTimeSource {
    @Suppress("SwallowedException") // неверный пояс — это `null`
    override fun now(timezone: String?): LocalMoment? {
        val zone = try {
            timezone?.let(ZoneId::of) ?: deviceZone()
        } catch (e: DateTimeException) {
            return null
        }
        val local = Instant.ofEpochMilli(clock.nowMillis()).atZone(zone)
        return LocalMoment(WeekDay.fromIso(local.dayOfWeek.value), local.hour * MINUTES_PER_HOUR + local.minute)
    }

    private companion object {
        const val MINUTES_PER_HOUR = 60
    }
}
