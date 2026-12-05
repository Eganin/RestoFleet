package ru.restofleet.server.domain.rule

import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.shared.shadow.WeekDay
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

/**
 * Рабочие часы в момент [at] (реш. 619, 631): местное время ресторана; ресторан без часов (или с неизвестной зоной)
 * — открыт всегда.
 */
fun Restaurant?.isOpenAt(at: Long): Boolean {
    val hours = this?.workHours
    val zone = this?.let {
        try {
            ZoneId.of(it.timezone)
        } catch (_: DateTimeException) {
            null
        }
    }
    if (hours == null || zone == null) return true
    val local = Instant.ofEpochMilli(at).atZone(zone)
    return hours.isOpen(WeekDay.fromIso(local.dayOfWeek.value), local.hour * MINUTES_PER_HOUR + local.minute)
}

/** Тревога правила открывается сразу: включено, без длительности, в рабочие часы (если нужно). */
fun RuleSettings.opensAt(restaurant: Restaurant?, at: Long): Boolean =
    enabled && durationSec == 0 && (!workHoursOnly || restaurant.isOpenAt(at))

/** Созрело ли условие с [since] к [now] (длительность и рабочие часы, реш. 619). */
fun RuleSettings.maturedAt(restaurant: Restaurant?, since: Long, now: Long): Boolean =
    enabled && now - since >= durationSec * MS_PER_SEC && (!workHoursOnly || restaurant.isOpenAt(now))

private const val MINUTES_PER_HOUR = 60
private const val MS_PER_SEC = 1_000L
