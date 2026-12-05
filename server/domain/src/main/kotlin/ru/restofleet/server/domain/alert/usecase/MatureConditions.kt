package ru.restofleet.server.domain.alert.usecase

import ru.restofleet.server.domain.alert.Alert
import ru.restofleet.server.domain.alert.AlertConditionRepository
import ru.restofleet.server.domain.alert.AlertRepository
import ru.restofleet.server.domain.alert.AlertState
import ru.restofleet.server.domain.alert.RuleEngine
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.realtime.EventBus
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.server.domain.rule.RuleSettingsResolver
import ru.restofleet.server.domain.rule.maturedAt
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator

/**
 * Тик созревания условий (реш. 619, раз в 15 с): условие, которое при приёме не открыло тревогу (длительность, рабочие
 * часы, правило было выключено), открывает её, когда держится `durationSec` и ресторан работает. Не открывает, если
 * тревога субъекта уже есть или была открыта после начала условия (ручное закрытие уважается). Возвращает число
 * открытых.
 */
@Suppress("LongParameterList")
class MatureConditions(
    private val conditions: AlertConditionRepository,
    private val alerts: AlertRepository,
    private val devices: DeviceRepository,
    private val restaurants: RestaurantRepository,
    private val rules: AlertRuleRepository,
    private val ids: IdGenerator,
    private val bus: EventBus,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(): Int {
        val now = clock.nowMillis()
        val opened = tx.inTransaction {
            val all = conditions.all()
            if (all.isEmpty()) return@inTransaction emptyList()
            val settings = RuleSettingsResolver(rules.list())
            val byKey = all.associateBy { it.key }
            val active = alerts.active(all.map { it.key.subject.deviceId }.toSet()).map { it.subject }.toSet()
            all.groupBy { it.key.subject }.mapNotNull { (subject, facts) ->
                if (subject in active || !RuleEngine.holds(subject, byKey)) return@mapNotNull null
                val since = facts.minOf { it.since }
                val last = alerts.lastOpenedAt(subject)
                val device = devices.findById(subject.deviceId)?.takeUnless { it.isDecommissioned }
                    ?: return@mapNotNull null
                val restaurant = restaurants.findById(device.restaurantId)
                val rule = settings.resolve(subject.rule, device.restaurantId, device.role)
                if ((last != null && last >= since) || !rule.maturedAt(restaurant, since, now)) return@mapNotNull null
                Alert(
                    ids.newId(), subject, device.restaurantId, AlertState.OPEN, now,
                    details = RuleEngine.details(subject, byKey),
                ).also { alerts.insert(it) }.id
            }
        }
        if (opened.isNotEmpty()) {
            tx.inTransaction { alerts.views(opened) }.forEach { bus.publish(RealtimeEvent.AlertChanged(it)) }
        }
        return opened.size
    }
}
