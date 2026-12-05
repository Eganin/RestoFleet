package ru.restofleet.server.api.command

import ru.restofleet.shared.protocol.rest.console.GroupCommandRequestDto
import ru.restofleet.shared.protocol.rest.console.GroupCommandDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.CommandConfirmationDto
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.command.GroupCommandView
import ru.restofleet.server.domain.command.GroupCommandRequest
import ru.restofleet.server.api.http.noStore
import kotlinx.serialization.KSerializer
import io.ktor.server.application.ApplicationCall
import ru.restofleet.server.api.access.actor
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.SerializationException
import ru.restofleet.server.api.AccessUseCases
import ru.restofleet.server.api.CommandUseCases
import ru.restofleet.server.api.access.accessibleDevice
import ru.restofleet.server.api.access.permitted
import ru.restofleet.server.api.access.requireUser
import ru.restofleet.server.api.access.scope
import ru.restofleet.server.domain.access.Permission
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.shared.kernel.mapError
import ru.restofleet.shared.protocol.CommandTypes
import ru.restofleet.server.api.error.ApiException
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.page
import ru.restofleet.server.api.http.parseJsonObject
import ru.restofleet.server.api.http.pathDeviceId
import ru.restofleet.server.api.http.pathParam
import ru.restofleet.server.domain.command.Command
import ru.restofleet.server.domain.command.CommandRequest
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.ShadowJson
import ru.restofleet.shared.protocol.dto.CommandRequestDto
import ru.restofleet.shared.protocol.rest.ApiErrorDto
import ru.restofleet.shared.protocol.rest.console.CommandDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.SendCommandRequestDto

/**
 * Команды (FR-BE-40): команда записывается `queued` и публикуется в `cmd/req` (офлайн-устройству брокер доставит её
 * при подключении). Отказ брокера — 503, команда остаётся в истории `failed/broker_unavailable` (реш. 238).
 */
fun Route.commandRoutes(useCases: CommandUseCases, access: AccessUseCases) {
    permitted(Permission.COMMAND_SEND) {
        post("/devices/{id}/commands") {
            val id = call.pathDeviceId()
            val request = call.receiveJson(SendCommandRequestDto.serializer())
            call.requireDangerousPermission(request.type)
            val result = useCases.send(
                CommandRequest(id, request.type, ShadowJson.fromJson(request.params), request.ttlSec),
                call.actor(),
                call.confirmToken(),
            )
            if (call.respondConfirmationRequired(result)) return@post
            val command = result.orThrow()
            call.response.header(HttpHeaders.Location, "/api/v1/commands/${command.cmdId}")
            call.respond(HttpStatusCode.Created, command.toDto())
        }
    }
    permitted(Permission.DEVICE_READ) {
        get("/devices/{id}/commands") {
            val history = useCases.history(call.accessibleDevice(access), call.page()).orThrow()
            call.respond(ItemsDto(history.map { it.toDto() }))
        }
        get("/commands/{cmdId}") {
            val command = useCases.get(call.pathParam("cmdId")).orThrow()
            // Команда чужого устройства для наблюдателя — 404, как и само устройство
            access.device(command.deviceId, call.scope()).mapError { ServerError.NotFound("command", command.cmdId) }
                .orThrow()
            call.respond(command.toDto())
        }
    }
    permitted(Permission.COMMAND_GROUP) {
        post("/restaurants/{id}/commands") {
            val restaurantId = RestaurantId(call.pathParam("id"))
            val request = call.receiveJson(GroupCommandRequestDto.serializer())
            call.requireDangerousPermission(request.type)
            val roles = request.roles.orEmpty().map {
                DeviceRole.fromCode(it) ?: throw ApiException.validation("roles", "unknown")
            }.toSet()
            val result = useCases.sendGroup(
                GroupCommandRequest(
                    restaurantId, request.type, ShadowJson.fromJson(request.params), roles, request.ttlSec,
                ),
                call.actor(),
                call.confirmToken(),
            )
            if (call.respondConfirmationRequired(result)) return@post
            val group = result.orThrow()
            call.response.header(HttpHeaders.Location, "/api/v1/group-commands/${group.group.id}")
            call.respond(HttpStatusCode.Created, group.toDto())
        }
        get("/group-commands/{id}") {
            call.respond(useCases.getGroup(call.pathParam("id")).orThrow().toDto())
        }
    }
}

private suspend fun <T> ApplicationCall.receiveJson(serializer: KSerializer<T>): T = try {
    RfJson.decodeFromJsonElement(serializer, parseJsonObject(receiveText()))
} catch (_: SerializationException) {
    throw ApiException(HttpStatusCode.BadRequest, ApiErrorDto("bad_request", "malformed request body"))
}

/** Опасные команды — только с правом `command.send_dangerous` (admin, реш. 613). */
private suspend fun ApplicationCall.requireDangerousPermission(type: String) {
    if (type in CommandTypes.DANGEROUS && !requireUser().can(Permission.COMMAND_SEND_DANGEROUS)) {
        throw ApiException(
            HttpStatusCode.Forbidden,
            ApiErrorDto("forbidden", "permission ${Permission.COMMAND_SEND_DANGEROUS.code} required"),
        )
    }
}

/** `X-RF-Confirm` (реш. 613); пустой заголовок — как его отсутствие. */
private fun ApplicationCall.confirmToken(): String? =
    request.headers[ConsolePaths.CONFIRM_HEADER]?.trim()?.takeIf { it.isNotEmpty() }

/** `428` + `CommandConfirmationDto` вместо ошибки; `true` — ответ отправлен. */
private suspend fun ApplicationCall.respondConfirmationRequired(result: Outcome<*, ServerError>): Boolean {
    val required = (result as? Outcome.Failure)?.error as? ServerError.ConfirmationRequired ?: return false
    noStore()
    respond(
        HttpStatusCode.PreconditionRequired,
        CommandConfirmationDto(required.token, required.expiresAt, required.summary),
    )
    return true
}

internal fun GroupCommandView.toDto() = GroupCommandDto(
    id = group.id,
    restaurantId = group.restaurantId.value,
    type = group.type,
    roles = group.roles.map { it.code }.sorted(),
    createdAt = group.createdAt,
    createdBy = group.createdBy,
    total = total,
    counts = counts.mapKeys { it.key.code },
)

internal fun Command.toDto() = CommandDto(
    cmdId = cmdId,
    deviceId = deviceId.value,
    type = type,
    params = ShadowJson.toJson(params),
    status = status.code,
    createdAt = createdAt,
    expiresAt = expiresAt,
    deliveredAt = deliveredAt,
    finishedAt = finishedAt,
    result = result,
    reason = reason,
    groupId = groupId,
)

/** Команда в формате `cmd/req` протокола — для `GET /poll/commands` (тот же контракт, что MQTT, реш. 222). */
internal fun Command.toRequestDto() = CommandRequestDto(
    cmdId = cmdId,
    type = type,
    params = ShadowJson.toJson(params),
    expiresAt = expiresAt,
    groupId = groupId,
)
