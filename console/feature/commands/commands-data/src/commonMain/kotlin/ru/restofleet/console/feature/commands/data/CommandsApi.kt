package ru.restofleet.console.feature.commands.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.network.Reply
import ru.restofleet.console.core.network.apiCall
import ru.restofleet.console.core.network.apiCallAlt
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.rest.console.CommandConfirmationDto
import ru.restofleet.shared.protocol.rest.console.CommandDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.DeviceDetailsDto
import ru.restofleet.shared.protocol.rest.console.GroupCommandDto
import ru.restofleet.shared.protocol.rest.console.GroupCommandRequestDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.SendCommandRequestDto

/** HTTP 428 Precondition Required: сервер просит подтвердить опасную команду (реш. 613). */
internal const val STATUS_CONFIRMATION_REQUIRED = 428

class CommandsApi(private val client: HttpClient) {
    suspend fun device(id: String): Outcome<DeviceDetailsDto, ConsoleError> = apiCall { client.get(ConsolePaths.device(id)) }

    /** [confirmToken] уходит только в заголовке `X-RF-Confirm`; в URL, теле и журнал он не попадает. */
    suspend fun send(
        id: String,
        type: String,
        params: Map<String, String>,
        confirmToken: String?,
    ): Outcome<Reply<CommandDto, CommandConfirmationDto>, ConsoleError> =
        apiCallAlt(STATUS_CONFIRMATION_REQUIRED) {
            client.post(ConsolePaths.deviceCommands(id)) {
                confirmToken?.let { header(ConsolePaths.CONFIRM_HEADER, it) }
                setBody(SendCommandRequestDto(type, params.toJson()))
            }
        }

    suspend fun history(id: String, limit: Int): Outcome<ItemsDto<CommandDto>, ConsoleError> =
        apiCall { client.get(ConsolePaths.deviceCommands(id)) { parameter("limit", limit) } }

    suspend fun status(cmdId: String): Outcome<CommandDto, ConsoleError> = apiCall { client.get(ConsolePaths.command(cmdId)) }

    suspend fun sendGroup(
        restaurantId: String,
        type: String,
        params: Map<String, String>,
        roles: List<String>?,
        confirmToken: String?,
    ): Outcome<Reply<GroupCommandDto, CommandConfirmationDto>, ConsoleError> =
        apiCallAlt(STATUS_CONFIRMATION_REQUIRED) {
            client.post(ConsolePaths.restaurantCommands(restaurantId)) {
                confirmToken?.let { header(ConsolePaths.CONFIRM_HEADER, it) }
                setBody(GroupCommandRequestDto(type, params.toJson(), roles))
            }
        }

    suspend fun group(id: String): Outcome<GroupCommandDto, ConsoleError> = apiCall { client.get(ConsolePaths.groupCommand(id)) }

    private fun Map<String, String>.toJson() = JsonObject(mapValues { JsonPrimitive(it.value) })
}
