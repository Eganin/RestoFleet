package ru.restofleet.server.api.restaurant

import ru.restofleet.server.api.error.ApiException
import ru.restofleet.shared.protocol.dto.WorkHoursDto
import ru.restofleet.server.api.access.actor
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import ru.restofleet.server.api.RestaurantUseCases
import ru.restofleet.server.api.access.permitted
import ru.restofleet.server.api.access.scope
import ru.restofleet.server.api.error.toApiException
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.pathParam
import ru.restofleet.server.api.http.requireText
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantDraft
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantPatch
import ru.restofleet.shared.protocol.rest.console.CreateRestaurantRequestDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.RestaurantDto
import ru.restofleet.shared.protocol.rest.console.UpdateRestaurantRequestDto

/** Рестораны (FR-BE-01): в К — через Swagger UI и dev-seed (`1-coursework.md` 4.5). */
fun Route.restaurantRoutes(useCases: RestaurantUseCases) {
    route("/restaurants") {
        permitted(Permission.RESTAURANT_READ) {
            get {
                val scope = call.scope()
                val counts = useCases.counts()
                val items = useCases.list().filter { scope.allows(it.id) }.map {
                    it.toDto().copy(
                        devicesTotal = counts.byRestaurant[it.id] ?: 0,
                        devicesOnline = counts.onlineByRestaurant[it.id] ?: 0,
                    )
                }
                call.respond(ItemsDto(items))
            }
            get("/{id}") {
                val id = RestaurantId(call.pathParam("id"))
                // Чужой ресторан наблюдателя — как несуществующий (реш. 612)
                if (!call.scope().allows(id)) throw ServerError.NotFound("restaurant", id.value).toApiException()
                val counts = useCases.counts()
                call.respond(
                    useCases.get(id).orThrow().toDto().copy(
                        devicesTotal = counts.byRestaurant[id] ?: 0,
                        devicesOnline = counts.onlineByRestaurant[id] ?: 0,
                    ),
                )
            }
        }
        permitted(Permission.RESTAURANT_WRITE) {
            post {
                val request = call.receive<CreateRestaurantRequestDto>()
                val created = useCases.create(request.toDraft(), call.actor()).orThrow()
                call.response.header(HttpHeaders.Location, "$RESTAURANTS_PATH/${created.id.value}")
                call.respond(HttpStatusCode.Created, created.toDto())
            }
            patch("/{id}") {
                val request = call.receive<UpdateRestaurantRequestDto>()
                val id = RestaurantId(call.pathParam("id"))
                call.respond(useCases.update(id, request.toPatch(), call.actor()).orThrow().toDto())
            }
        }
    }
}

private const val RESTAURANTS_PATH = "/api/v1/restaurants"
private const val MAX_TEXT = 200

internal fun Restaurant.toDto() = RestaurantDto(
    id.value, code, name, city, address, timezone, createdAt, updatedAt, workHours?.let(WorkHoursDto::from),
)

private fun CreateRestaurantRequestDto.toDraft() = RestaurantDraft(
    code = requireText("code", code, MAX_TEXT),
    name = requireText("name", name, MAX_TEXT),
    city = requireText("city", city, MAX_TEXT),
    address = requireText("address", address, MAX_TEXT),
    timezone = requireText("timezone", timezone, MAX_TEXT),
    workHours = workHours?.toSchedule(),
)

/** Код ресторана неизменяем (реш. 620): в PATCH его нет, лишнее поле `code` игнорируется. */
private fun UpdateRestaurantRequestDto.toPatch() = RestaurantPatch(
    name = name?.let { requireText("name", it, MAX_TEXT) },
    city = city?.let { requireText("city", it, MAX_TEXT) },
    address = address?.let { requireText("address", it, MAX_TEXT) },
    timezone = timezone?.let { requireText("timezone", it, MAX_TEXT) },
    workHours = workHours?.toSchedule(),
    clearWorkHours = when {
        clearWorkHours == true && workHours != null ->
            throw ApiException.validation("clearWorkHours", "with_work_hours")
        else -> clearWorkHours == true
    },
)
