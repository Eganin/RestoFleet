package ru.restofleet.server.api.device

import ru.restofleet.server.api.access.actor
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import ru.restofleet.server.api.AccessUseCases
import ru.restofleet.server.api.DeviceUseCases
import ru.restofleet.server.api.access.accessibleDevice
import ru.restofleet.server.api.access.permitted
import ru.restofleet.server.api.access.restaurantIdsOrNull
import ru.restofleet.server.api.access.scope
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.api.error.ApiException
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.booleanParam
import ru.restofleet.server.api.http.page
import ru.restofleet.server.api.http.pathDeviceId
import ru.restofleet.server.api.http.queryParam
import ru.restofleet.server.api.http.requireText
import ru.restofleet.server.api.http.timeRange
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.protocol.rest.console.ItemsDto

/**
 * Устройства (FR-BE-01, 04, 11): список с фильтрами, карточка, вывод из эксплуатации (`DELETE`, запись остаётся со
 * статусом `decommissioned`, реш. 248) и истории — от новых к старым, `[from, to)`, `limit`/`offset`.
 */
fun Route.deviceRoutes(useCases: DeviceUseCases, access: AccessUseCases) {
    route("/devices") {
        permitted(Permission.DEVICE_READ) {
            get {
                val filter = call.deviceFilter().copy(restaurantIds = call.scope().restaurantIdsOrNull())
                call.respond(ItemsDto(useCases.list(filter, call.page()).map { it.toDto() }))
            }
            route("/{id}") {
                get {
                    call.respond(useCases.get(call.accessibleDevice(access)).orThrow().toDto())
                }
                get("/telemetry") {
                    val metrics = call.metrics()
                    val items = useCases.telemetry(call.accessibleDevice(access), call.timeRange(), call.page())
                        .orThrow()
                    call.respond(ItemsDto(items.map { it.toDto(metrics) }))
                }
                get("/probes") {
                    val target = call.queryParam("target")
                    val id = call.accessibleDevice(access)
                    val items = useCases.probes(id, call.timeRange(), target, call.page()).orThrow()
                    call.respond(ItemsDto(items.map { it.toDto() }))
                }
                get("/events") {
                    val type = call.queryParam("type")
                    val id = call.accessibleDevice(access)
                    val items = useCases.events(id, call.timeRange(), type, call.page()).orThrow()
                    call.respond(ItemsDto(items.map { it.toDto() }))
                }
            }
        }
        permitted(Permission.DEVICE_DECOMMISSION) {
            delete("/{id}") {
                call.respond(useCases.decommission(call.pathDeviceId(), call.actor()).orThrow().toDto())
            }
        }
    }
}

/**
 * `?restaurant=&role=&status=&q=&version=&problems=`: неизвестная роль или статус — 400 (а не пустой список);
 * `q` ≤ 100 символов, `version` ≤ 64 (реш. 424).
 */
private fun ApplicationCall.deviceFilter(): DeviceFilter = DeviceFilter(
    restaurantId = queryParam("restaurant")?.let(::RestaurantId),
    role = queryParam("role")?.let { DeviceRole.fromCode(it) ?: throw ApiException.validation("role", "unknown") },
    status = queryParam("status")
        ?.let { DeviceStatus.fromCode(it) ?: throw ApiException.validation("status", "unknown") },
    query = queryParam("q")?.trim()?.let { requireText("q", it, MAX_QUERY) },
    agentVersion = queryParam("version")?.let { requireText("version", it, MAX_VERSION) },
    problemsOnly = booleanParam("problems") ?: false,
    app = queryParam("app")?.let { requireText("app", it, MAX_APP) },
    appVersionLt = queryParam("appVersionLt")
        ?.let { it.toLongOrNull() ?: throw ApiException.validation("appVersionLt", "not_integer") },
)

private const val MAX_QUERY = 100
private const val MAX_VERSION = 64
private const val MAX_APP = 255

/** `?metric=batteryLevel,tempC` — проекция полей (план 2.3); без параметра — все поля. */
private fun ApplicationCall.metrics(): Set<String> {
    val requested = queryParam("metric")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        ?: return TelemetryMetrics.ALL
    requested.firstOrNull { it !in TelemetryMetrics.ALL }?.let { throw ApiException.validation("metric", "unknown") }
    return requested
}
