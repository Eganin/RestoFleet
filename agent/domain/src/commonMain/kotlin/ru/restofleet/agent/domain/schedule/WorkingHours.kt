package ru.restofleet.agent.domain.schedule

import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.port.LocalTimeSource

/**
 * Открыт ли ресторан сейчас по `desired.workHours` в поясе `desired.timezone` (AG-52). Часы не заданы — открыт всегда
 * (реш. 631); пояс неизвестен — тоже открыт: лишняя тревога лучше пропущенной (реш. 701).
 */
class WorkingHours(private val localTime: LocalTimeSource) {
    fun isOpen(shadow: DesiredShadow?): Boolean {
        val schedule = shadow?.workHours
        val now = schedule?.let { localTime.now(shadow.timezone) }
        return schedule == null || now == null || schedule.isOpen(now.day, now.minuteOfDay)
    }

    companion object {
        /** Без часов: для мест, где рабочие часы не учитываются (и тестов). */
        val ALWAYS_OPEN = WorkingHours { null }
    }
}
