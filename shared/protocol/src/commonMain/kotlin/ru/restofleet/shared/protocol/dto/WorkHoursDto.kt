package ru.restofleet.shared.protocol.dto

import kotlinx.serialization.Serializable
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

/**
 * Рабочие часы ресторана (FR-CN-15, реш. 620, 631): [days] — `mon` … `sun` → интервалы `HH:mm`; нет дня — выходной.
 * Один формат для REST (`RestaurantDto`) и MQTT (`desired.workHours`). Проверка — `toSchedule().validate()`.
 */
@Serializable
data class WorkHoursDto(val days: Map<String, List<WorkIntervalDto>> = emptyMap()) {
    fun toSchedule(): WorkSchedule =
        WorkSchedule(days.mapValues { (_, intervals) -> intervals.map { WorkInterval(it.from, it.to) } })

    companion object {
        fun from(schedule: WorkSchedule): WorkHoursDto = WorkHoursDto(
            schedule.days.mapValues { (_, intervals) -> intervals.map { WorkIntervalDto(it.from, it.to) } },
        )
    }
}

/**
 * `from` включительно, `to` — нет; `to < from` — через полночь (принадлежит дню начала), `to = "24:00"` — до конца
 * дня.
 */
@Serializable
data class WorkIntervalDto(val from: String, val to: String)
