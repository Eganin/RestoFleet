package ru.restofleet.console.feature.commands.data

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.network.Reply
import ru.restofleet.console.feature.commands.domain.CommandRecord
import ru.restofleet.console.feature.commands.domain.CommandState
import ru.restofleet.console.feature.commands.domain.CommandType
import ru.restofleet.console.feature.commands.domain.CommandsRepository
import ru.restofleet.console.feature.commands.domain.Confirmation
import ru.restofleet.console.feature.commands.domain.DeviceInfo
import ru.restofleet.console.feature.commands.domain.Dispatch
import ru.restofleet.console.feature.commands.domain.GroupCommand
import ru.restofleet.console.feature.commands.domain.GroupCommandRequest
import ru.restofleet.console.feature.commands.domain.GroupCommandsRepository
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.map
import ru.restofleet.shared.protocol.rest.console.CommandConfirmationDto
import ru.restofleet.shared.protocol.rest.console.CommandDto
import ru.restofleet.shared.protocol.rest.console.GroupCommandDto

class CommandsRepositoryImpl(private val api: CommandsApi) : CommandsRepository, GroupCommandsRepository {
    override suspend fun device(deviceId: String): Outcome<DeviceInfo, ConsoleError> =
        api.device(deviceId).map { DeviceInfo(it.device.mode, it.device.name ?: it.device.id) }

    override suspend fun send(
        deviceId: String,
        type: CommandType,
        params: Map<String, String>,
        confirmToken: String?,
    ): Outcome<Dispatch<CommandRecord>, ConsoleError> =
        api.send(deviceId, type.wire, params, confirmToken).map { reply -> reply.toDispatch { it.toDomain() } }

    override suspend fun history(deviceId: String, limit: Int) =
        api.history(deviceId, limit).map { dto -> dto.items.map { it.toDomain() } }

    override suspend fun status(cmdId: String) = api.status(cmdId).map { it.toDomain() }

    override suspend fun send(request: GroupCommandRequest, confirmToken: String?): Outcome<Dispatch<GroupCommand>, ConsoleError> =
        api.sendGroup(
            request.restaurantId, request.type.wire, request.params,
            request.roles.map { it.wire }.sorted().ifEmpty { null }, confirmToken,
        ).map { reply -> reply.toDispatch { it.toDomain() } }

    override suspend fun progress(id: String): Outcome<GroupCommand, ConsoleError> = api.group(id).map { it.toDomain() }
}

private inline fun <D, T> Reply<D, CommandConfirmationDto>.toDispatch(transform: (D) -> T): Dispatch<T> = when (this) {
    is Reply.Ok -> Dispatch.Accepted(transform(value))
    is Reply.Alt -> Dispatch.NeedsConfirmation(Confirmation(value.confirmToken, value.summary, value.expiresAt))
}

internal fun CommandDto.toDomain() = CommandRecord(
    cmdId = cmdId,
    type = type,
    state = CommandState.fromWire(status),
    createdAt = createdAt,
    deliveredAt = deliveredAt,
    finishedAt = finishedAt,
    reason = reason,
    result = result.orEmpty(),
)

internal fun GroupCommandDto.toDomain() = GroupCommand(id, restaurantId, type, roles, createdAt, total, counts)
