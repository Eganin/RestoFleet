package ru.restofleet.server.domain.report.usecase

import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.availability.visible
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.report.ProblemDeviceRow
import ru.restofleet.server.domain.report.Report
import ru.restofleet.server.domain.report.ReportQuery
import ru.restofleet.server.domain.report.ReportRepository
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.flatMap
import ru.restofleet.shared.kernel.map

/**
 * Отчёт «Проблемные устройства» (FR-BE-55; план 5.3, реш. 657): топ-[TOP] активных устройств области по числу тревог,
 * открытых в окне, затем по минутам offline; устройства без тревог и без offline в отчёт не входят.
 */
class BuildProblemDevicesReport(
    private val restaurants: RestaurantRepository,
    private val reports: ReportRepository,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        query: ReportQuery,
        scope: RestaurantScope,
    ): Outcome<Report<ProblemDeviceRow>, ServerError> {
        val now = clock.nowMillis()
        return Window.resolve(query.from, query.to, now, ReportQuery.DEFAULT_SPAN_MS).flatMap { window ->
            tx.inTransaction {
                restaurants.visible(scope, query.restaurant).map { visible ->
                    val byId = visible.associateBy { it.id }
                    val alerts = reports.alertCounts(window)
                    val rows = reports.deviceUptime(window, now).mapNotNull { device ->
                        val restaurant = byId[device.restaurantId] ?: return@mapNotNull null
                        ProblemDeviceRow(
                            deviceId = device.deviceId,
                            name = device.name,
                            restaurant = restaurant,
                            alerts = alerts[device.deviceId] ?: 0,
                            offlineMin = device.offlineMs(window, now) / MINUTE_MS,
                        )
                    }
                    Report(
                        window,
                        rows.filter { it.alerts > 0 || it.offlineMin > 0 }
                            .sortedWith(
                                compareByDescending<ProblemDeviceRow> { it.alerts }
                                    .thenByDescending { it.offlineMin }
                                    .thenBy { it.deviceId.value },
                            )
                            .take(TOP),
                    )
                }
            }
        }
    }

    companion object {
        /** Размер топа (реш. 657). */
        const val TOP = 20
        private const val MINUTE_MS = 60_000L
    }
}
