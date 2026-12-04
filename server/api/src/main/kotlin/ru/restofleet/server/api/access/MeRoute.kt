package ru.restofleet.server.api.access

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import ru.restofleet.server.domain.access.Principal
import ru.restofleet.shared.protocol.rest.console.MeDto

/** `GET /me` (реш. 612): роль, рестораны наблюдателя и права — консоль строит по ним видимость действий. */
fun Route.meRoute() {
    get("/me") {
        call.respond(call.requireUser().toMeDto())
    }
}

internal fun Principal.toMeDto() = MeDto(
    userId = userId,
    login = login,
    role = role.code,
    restaurantIds = restaurantIds.map { it.value }.sorted(),
    permissions = permissions.map { it.code }.sorted(),
)
