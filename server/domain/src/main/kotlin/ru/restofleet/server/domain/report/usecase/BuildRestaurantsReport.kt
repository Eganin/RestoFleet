package ru.restofleet.server.domain.report.usecase

import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.availability.AvailabilityRepository
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.availability.visible
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.report.BACKEND_TARGET
import ru.restofleet.server.domain.report.Report
import ru.restofleet.server.domain.report.ReportQuery
import ru.restofleet.server.domain.report.ReportRepository
import ru.restofleet.server.domain.report.RestaurantAvailabilityRow
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.flatMap
import ru.restofleet.shared.kernel.map

/**
 * Отчёт «Доступность ресторанов» (FR-BE-55; план 5.3): по ресторану — активные устройства, доля времени online
 * (сумма online / сумма времени, когда устройство существовало в окне) и доля успешных проб `api` по `probe_1h`.
 */
class BuildRestaurantsReport(
    private val restaurants: RestaurantRepository,
    private val reports: ReportRepository,
    private val availability: AvailabilityRepository,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        query: ReportQuery,
        scope: RestaurantScope,
    ): Outcome<Report<RestaurantAvailabilityRow>, ServerError> {
        val now = clock.nowMillis()
        return Window.resolve(query.from, query.to, now, ReportQuery.DEFAULT_SPAN_MS).flatMap { window ->
            tx.inTransaction {
                restaurants.visible(scope, query.restaurant).map { visible ->
                    val uptime = reports.deviceUptime(window, now).groupBy { it.restaurantId }
                    val backend = availability.totals(BACKEND_TARGET, window).associateBy { it.restaurantId }
                    Report(
                        window,
                        visible.map { restaurant ->
                            val devices = uptime[restaurant.id].orEmpty().filter { it.exposureMs(window, now) > 0 }
                            val exposure = devices.sumOf { it.exposureMs(window, now) }
                            val online = devices.sumOf { minOf(it.onlineMs, it.exposureMs(window, now)) }
                            RestaurantAvailabilityRow(
                                restaurant = restaurant,
                                devices = devices.size,
                                deviceOnlineRatio = if (exposure > 0) online.toDouble() / exposure else null,
                                backendUpRatio = backend[restaurant.id]?.upRatio,
                            )
                        },
                    )
                }
            }
        }
    }
}
