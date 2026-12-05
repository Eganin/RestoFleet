package ru.restofleet.agent.domain.port

import ru.restofleet.shared.shadow.WeekDay

/** Момент в местном времени ресторана: день недели и минута суток `0..1439`. */
data class LocalMoment(val day: WeekDay, val minuteOfDay: Int)

/**
 * Местное время сейчас в часовом поясе [timezone] (IANA, `Europe/Moscow`); `null` у пояса — пояс устройства.
 * Неизвестный пояс — `null` (перевод времени в domain нет: java.time — в адаптере, реш. 631).
 */
fun interface LocalTimeSource {
    fun now(timezone: String?): LocalMoment?
}
