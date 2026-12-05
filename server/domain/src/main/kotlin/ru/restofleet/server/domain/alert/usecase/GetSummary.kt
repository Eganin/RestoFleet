package ru.restofleet.server.domain.alert.usecase

import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.alert.AlertFilter
import ru.restofleet.server.domain.alert.AlertRepository
import ru.restofleet.server.domain.alert.Summary
import ru.restofleet.server.domain.alert.SummaryBuilder
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.FleetQueries
import ru.restofleet.server.domain.incident.IncidentRepository
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Clock

/**
 * `GET /summary` и WS `summary_changed` (FR-CN-02): счётчики устройств и тревог — точные; рестораны с проблемами —
 * по первым [MAX_ALERTS] незакрытым тревогам (защита от «шторма»: ответ остаётся быстрым).
 */
class GetSummary(
    private val fleet: FleetQueries,
    private val alerts: AlertRepository,
    private val restaurants: RestaurantRepository,
    private val incidents: IncidentRepository,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    /**
     * [scope] наблюдателя (реш. 612): устройства, тревоги, рестораны и инциденты только его ресторанов; счётчики
     * тревог — по выборке (у наблюдателя их немного).
     */
    suspend operator fun invoke(scope: RestaurantScope = RestaurantScope.All): Summary = tx.inTransaction {
        val only = (scope as? RestaurantScope.Only)?.ids
        val deviceCounts = fleet.counts(offlineSince = clock.nowMillis() - HOUR_MS, restaurantIds = only)
        val active = alerts.list(
            AlertFilter(activeOnly = true, restaurantIds = only), PageRequest.of(limit = MAX_ALERTS),
        )
        val visibleIncidents = incidents.open().filter { i -> only == null || i.restaurants.any { it in only } }
        val counts = if (only == null) alerts.activeCounts() else null
        SummaryBuilder.build(
            deviceCounts, active, restaurants.list().filter { scope.allows(it.id) }, visibleIncidents, counts,
        )
    }

    private companion object {
        const val HOUR_MS = 60L * 60 * 1000
        const val MAX_ALERTS = PageRequest.MAX_LIMIT
    }
}
