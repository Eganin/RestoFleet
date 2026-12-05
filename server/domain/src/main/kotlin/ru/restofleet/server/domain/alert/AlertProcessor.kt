package ru.restofleet.server.domain.alert

import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.server.domain.rule.RuleCatalog
import ru.restofleet.server.domain.rule.RuleSettingsResolver
import ru.restofleet.server.domain.rule.opensAt
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.shared.kernel.IdGenerator

/**
 * Правила в транзакции приёма (реш. 414): `IngestBatch` и `HandleStatus` зовут [process] до commit, поэтому ack
 * брокеру после commit покрывает и тревоги, а повторная доставка ничего не дублирует (факты-условия и
 * дедупликация). Входы одного вызова обрабатываются по времени; выведенные и неизвестные устройства пропускаются.
 */
class AlertProcessor(
    private val alerts: AlertRepository,
    private val conditions: AlertConditionRepository,
    private val devices: DeviceRepository,
    private val ids: IdGenerator,
    private val params: RuleParams,
    private val rules: AlertRuleRepository,
    private val restaurantsRepo: RestaurantRepository,
) {
    /** Идентификаторы открытых и закрытых этим вызовом тревог — их публикуют после commit. */
    suspend fun process(inputs: List<RuleInput>): List<String> {
        if (inputs.isEmpty()) return emptyList()
        val deviceIds = inputs.map { it.deviceId }.toSet()
        val known = devices.findByIds(deviceIds).filterNot { it.isDecommissioned }.associateBy { it.id }
        val restaurants = known.mapValues { it.value.restaurantId }
        // Настройки правил (реш. 619): переопределений десятки — читаются один раз на вызов
        val settings = RuleSettingsResolver(rules.list())
        val places = restaurants.values.toSet().associateWith { restaurantsRepo.findById(it) }
        val initial = conditions.active(restaurants.keys).associateBy { it.key }
        var current = initial
        val open = alerts.active(restaurants.keys).toMutableList()
        val changed = linkedSetOf<String>()
        inputs.sortedBy { it.ts }.forEach { input ->
            val restaurantId = restaurants[input.deviceId] ?: return@forEach
            val role = known[input.deviceId]?.role
            val outcome = RuleEngine.evaluate(input, current, open, paramsFor(settings, restaurantId, role))
            current = outcome.conditions
            outcome.changes.forEach { change ->
                when (change) {
                    is AlertChange.Open -> {
                        // Выключено, с длительностью или вне рабочих часов — условие ждёт тика созревания
                        val rule = settings.resolve(change.subject.rule, restaurantId, role)
                        if (!rule.opensAt(places[restaurantId], change.at)) return@forEach
                        val alert = Alert(
                            id = ids.newId(), subject = change.subject, restaurantId = restaurantId,
                            state = AlertState.OPEN, openedAt = change.at, details = change.details,
                        )
                        alerts.insert(alert)
                        open += alert
                        changed += alert.id
                    }
                    is AlertChange.AutoResolve -> {
                        val index = open.indexOfFirst { it.id == change.alertId }
                        // Частичная запись: снимок [open] прочитан без блокировки (RV-5)
                        if (alerts.autoResolve(change.alertId, change.at)) changed += change.alertId
                        open[index] = open[index].copy(state = AlertState.RESOLVED, resolvedAt = change.at, auto = true)
                    }
                }
            }
        }
        (initial.keys - current.keys).forEach { conditions.delete(it) }

        current.values.filter { initial[it.key] != it }.forEach { conditions.upsert(it) }
        return changed.toList()
    }

    /** R-06 — пороги свободного места из настроек правила устройства (конфигурация — нижний уровень). */
    private fun paramsFor(settings: RuleSettingsResolver, restaurantId: RestaurantId, role: DeviceRole?): RuleParams {
        val r06 = settings.resolve(RuleId.R06, restaurantId, role)
        val enter = r06.param(RuleCatalog.FREE_MB_ENTER)?.toLong() ?: params.freeMbEnter
        val exit = (r06.param(RuleCatalog.FREE_MB_EXIT)?.toLong() ?: params.freeMbExit).coerceAtLeast(enter)
        return RuleParams(enter, exit)
    }
}
