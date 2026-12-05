package ru.restofleet.server.domain.report

import ru.restofleet.server.domain.incident.IncidentKind
import ru.restofleet.server.domain.restaurant.Restaurant

/** Отчёты в таблицы CSV (реш. 622): заголовки по-русски, окно отчёта — в зоне ресторана строки. */
object ReportTables {
    private val PERIOD = listOf("Начало", "Конец")

    fun restaurants(report: Report<RestaurantAvailabilityRow>): CsvTable = CsvTable(
        listOf("Код ресторана", "Ресторан") + PERIOD +
            listOf("Устройств", "Доля online устройств", "Доступность бэкенда (api)"),
        report.rows.map { row ->
            restaurantCells(row.restaurant) + period(report, row.restaurant) + listOf(
                CsvCell.Integer(row.devices.toLong()),
                CsvCell.Ratio(row.deviceOnlineRatio),
                CsvCell.Ratio(row.backendUpRatio),
            )
        },
    )

    fun problemDevices(report: Report<ProblemDeviceRow>): CsvTable = CsvTable(
        listOf("Устройство", "Имя", "Код ресторана", "Ресторан") + PERIOD + listOf("Тревог", "Минут offline"),
        report.rows.map { row ->
            listOf(CsvCell.Text(row.deviceId.value), CsvCell.Text(row.name)) + restaurantCells(row.restaurant) +
                period(report, row.restaurant) +
                listOf(CsvCell.Integer(row.alerts.toLong()), CsvCell.Integer(row.offlineMin))
        },
    )

    fun backend(report: Report<BackendRow>): CsvTable = CsvTable(
        listOf("Код ресторана", "Ресторан") + PERIOD + listOf("Доступность api", "p95 api, мс") +
            IncidentKind.entries.map { "Инциденты ${it.code}" },
        report.rows.map { row ->
            restaurantCells(row.restaurant) + period(report, row.restaurant) +
                listOf(CsvCell.Ratio(row.upRatio), CsvCell.Integer(row.p95Ms)) +
                IncidentKind.entries.map { CsvCell.Integer((row.incidents[it] ?: 0).toLong()) }
        },
    )

    private fun restaurantCells(restaurant: Restaurant): List<CsvCell> =
        listOf(CsvCell.Text(restaurant.code), CsvCell.Text(restaurant.name))

    private fun period(report: Report<*>, restaurant: Restaurant): List<CsvCell> = listOf(
        CsvCell.Time(report.window.from, restaurant.timezone),
        CsvCell.Time(report.window.to, restaurant.timezone),
    )
}
