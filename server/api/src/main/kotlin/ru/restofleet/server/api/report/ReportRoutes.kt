package ru.restofleet.server.api.report

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import ru.restofleet.server.api.ReportUseCases
import ru.restofleet.server.api.access.permitted
import ru.restofleet.server.api.access.scope
import ru.restofleet.server.api.alert.toRef
import ru.restofleet.server.api.error.ApiException
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.intParam
import ru.restofleet.server.api.http.queryParam
import ru.restofleet.server.api.http.timeRange
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.domain.availability.Availability
import ru.restofleet.server.domain.availability.AvailabilityQuery
import ru.restofleet.server.domain.report.BackendRow
import ru.restofleet.server.domain.report.CsvTable
import ru.restofleet.server.domain.report.CsvWriter
import ru.restofleet.server.domain.report.ProblemDeviceRow
import ru.restofleet.server.domain.report.Report
import ru.restofleet.server.domain.report.ReportQuery
import ru.restofleet.server.domain.report.ReportTables
import ru.restofleet.server.domain.report.RestaurantAvailabilityRow
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.protocol.rest.console.AvailabilityBucketDto
import ru.restofleet.shared.protocol.rest.console.AvailabilityDto
import ru.restofleet.shared.protocol.rest.console.AvailabilityIncidentDto
import ru.restofleet.shared.protocol.rest.console.BackendAvailabilityRowDto
import ru.restofleet.shared.protocol.rest.console.ProblemDeviceRowDto
import ru.restofleet.shared.protocol.rest.console.ReportDto
import ru.restofleet.shared.protocol.rest.console.ReportFormats
import ru.restofleet.shared.protocol.rest.console.ReportKinds
import ru.restofleet.shared.protocol.rest.console.RestaurantAvailabilityDto
import ru.restofleet.shared.protocol.rest.console.RestaurantAvailabilityRowDto
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Доступность (FR-BE-38, CN-11) и отчёты (FR-BE-55) — ДМ5, реш. 622, 657. Наблюдатель видит только свои рестораны;
 * чужой `restaurant` — 404. Отчёт `?format=csv` — вложение `text/csv` (UTF-8 с BOM, `;`, защита от формул).
 */
fun Route.reportRoutes(useCases: ReportUseCases) {
    permitted(Permission.AVAILABILITY_READ) {
        get("/availability") {
            val range = call.timeRange()
            val query = AvailabilityQuery(
                target = call.queryParam("target") ?: throw ApiException.validation("target", "required"),
                from = range.from,
                to = range.to,
                bucketSec = call.intParam("bucket"),
                restaurant = call.restaurantParam(),
            )
            call.respond(useCases.availability(query, call.scope()).orThrow().toDto())
        }
    }
    permitted(Permission.REPORT_READ) {
        route("/reports") {
            get("/${ReportKinds.RESTAURANTS}") {
                val csv = call.csvRequested()
                val report = useCases.restaurants(call.reportQuery(), call.scope()).orThrow()
                if (csv) {
                    call.respondCsv(ReportKinds.RESTAURANTS, report, ReportTables.restaurants(report))
                } else {
                    call.respond(ReportDto(report.window.from, report.window.to, report.rows.map { it.toDto() }))
                }
            }
            get("/${ReportKinds.PROBLEM_DEVICES}") {
                val csv = call.csvRequested()
                val report = useCases.problemDevices(call.reportQuery(), call.scope()).orThrow()
                if (csv) {
                    call.respondCsv(ReportKinds.PROBLEM_DEVICES, report, ReportTables.problemDevices(report))
                } else {
                    call.respond(ReportDto(report.window.from, report.window.to, report.rows.map { it.toDto() }))
                }
            }
            get("/${ReportKinds.BACKEND}") {
                val csv = call.csvRequested()
                val report = useCases.backend(call.reportQuery(), call.scope()).orThrow()
                if (csv) {
                    call.respondCsv(ReportKinds.BACKEND, report, ReportTables.backend(report))
                } else {
                    call.respond(ReportDto(report.window.from, report.window.to, report.rows.map { it.toDto() }))
                }
            }
        }
    }
}

private fun ApplicationCall.restaurantParam(): RestaurantId? = queryParam("restaurant")?.let(::RestaurantId)

private fun ApplicationCall.reportQuery(): ReportQuery {
    val range = timeRange()
    return ReportQuery(range.from, range.to, restaurantParam())
}

/** `?format=json|csv`, по умолчанию JSON; иное — 400 `format:unsupported`. */
private fun ApplicationCall.csvRequested(): Boolean = when (queryParam("format")) {
    null, ReportFormats.JSON -> false
    ReportFormats.CSV -> true
    else -> throw ApiException.validation("format", "unsupported")
}

private suspend fun ApplicationCall.respondCsv(kind: String, report: Report<*>, table: CsvTable) {
    val name = "$kind-${FILE_TIME.format(Instant.ofEpochMilli(report.window.from))}-" +
        "${FILE_TIME.format(Instant.ofEpochMilli(report.window.to))}.csv"
    response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"$name\"")
    respondText(CsvWriter.write(table), ContentType.Text.CSV.withCharset(Charsets.UTF_8))
}

/** Время в имени файла — UTC без двоеточий (`20261105T0800Z`). */
private val FILE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm'Z'").withZone(ZoneOffset.UTC)

internal fun Availability.toDto() = AvailabilityDto(
    target = target,
    from = plan.from,
    to = plan.to,
    bucketSec = plan.size.seconds,
    restaurants = restaurants.map { row ->
        RestaurantAvailabilityDto(
            restaurant = row.restaurant.toRef(),
            buckets = row.buckets.map { AvailabilityBucketDto(it.ts, it.upRatio, it.p95Ms, it.samples.toInt()) },
            incidents = row.incidents.map { AvailabilityIncidentDto(it.id, it.kind.code, it.startedAt, it.resolvedAt) },
        )
    },
)

internal fun RestaurantAvailabilityRow.toDto() =
    RestaurantAvailabilityRowDto(restaurant.toRef(), devices, deviceOnlineRatio, backendUpRatio)

internal fun ProblemDeviceRow.toDto() =
    ProblemDeviceRowDto(deviceId.value, name, restaurant.toRef(), alerts, offlineMin)

internal fun BackendRow.toDto() = BackendAvailabilityRowDto(
    restaurant = restaurant.toRef(),
    upRatio = upRatio,
    p95Ms = p95Ms,
    incidents = incidents.mapKeys { it.key.code },
)
