package ru.restofleet.server.domain.report.usecase

import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.availability.AvailabilityRepository
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.availability.visible
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TimeRange
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.incident.IncidentFilter
import ru.restofleet.server.domain.incident.IncidentRepository
import ru.restofleet.server.domain.report.BACKEND_TARGET
import ru.restofleet.server.domain.report.BackendRow
import ru.restofleet.server.domain.report.Report
import ru.restofleet.server.domain.report.ReportQuery
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.flatMap
import ru.restofleet.shared.kernel.map

/**
 * Отчёт «Бэкенд» (FR-BE-55; план 5.3): по ресторану — доля успешных проб `api` и p95 по `probe_1h` (гистограмма,
 * точность ± корзина) и число инцидентов любых целей, пересекающих окно, по видам.
 */
class BuildBackendReport(
    private val restaurants: RestaurantRepository,
    private val availability: AvailabilityRepository,
    private val incidents: IncidentRepository,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(query: ReportQuery, scope: RestaurantScope): Outcome<Report<BackendRow>, ServerError> {
        val now = clock.nowMillis()
        return Window.resolve(query.from, query.to, now, ReportQuery.DEFAULT_SPAN_MS).flatMap { window ->
            tx.inTransaction {
                restaurants.visible(scope, query.restaurant).map { visible ->
                    val totals = availability.totals(BACKEND_TARGET, window).associateBy { it.restaurantId }
                    val overlapping = incidents.list(
                        IncidentFilter(range = TimeRange(window.from, window.to)),
                        PageRequest.of(PageRequest.MAX_LIMIT),
                    )
                    Report(
                        window,
                        visible.map { restaurant ->
                            val sample = totals[restaurant.id]
                            val kinds = overlapping.filter { restaurant.id in it.restaurants }
                                .groupingBy { it.kind }.eachCount()
                            BackendRow(restaurant, sample?.upRatio, sample?.p95, kinds)
                        },
                    )
                }
            }
        }
    }
}
