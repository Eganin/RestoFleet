package ru.restofleet.server.data.db

import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import ru.restofleet.server.domain.command.CommandConfirmation
import ru.restofleet.server.domain.command.ConfirmationRepository
import ru.restofleet.server.domain.command.GroupCommand
import ru.restofleet.server.domain.command.GroupCommandRepository
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.protocol.ShadowJson

/** `group_commands` (реш. 614). */
internal class ExposedGroupCommandRepository : GroupCommandRepository {
    override suspend fun insert(group: GroupCommand) {
        GroupCommandsTable.insert {
            it[id] = group.id
            it[restaurantId] = group.restaurantId.value.toUuid()
            it[type] = group.type
            it[params] = ShadowJson.encode(group.params)
            it[roles] = group.roles.map { role -> role.code }.sorted()
            it[createdBy] = group.createdBy
            it[createdAt] = group.createdAt.toTimestamp()
        }
    }

    override suspend fun find(id: String): GroupCommand? =
        GroupCommandsTable.selectAll().where { GroupCommandsTable.id eq id }.singleOrNull()?.let { row ->
            GroupCommand(
                id = row[GroupCommandsTable.id],
                restaurantId = RestaurantId(row[GroupCommandsTable.restaurantId].toString()),
                type = row[GroupCommandsTable.type],
                params = ShadowJson.decode(row[GroupCommandsTable.params]),
                roles = row[GroupCommandsTable.roles].mapNotNull { DeviceRole.fromCode(it) }.toSet(),
                createdBy = row[GroupCommandsTable.createdBy],
                createdAt = row[GroupCommandsTable.createdAt].toMillis(),
            )
        }
}

/** `command_confirmations` (реш. 613): только хэш токена. */
internal class ExposedConfirmationRepository : ConfirmationRepository {
    override suspend fun insert(confirmation: CommandConfirmation) {
        CommandConfirmationsTable.insert {
            it[tokenHash] = confirmation.tokenHash
            it[userId] = confirmation.userId.toUuid()
            it[target] = confirmation.target
            it[payloadHash] = confirmation.payloadHash
            it[expiresAt] = confirmation.expiresAt.toTimestamp()
            it[usedAt] = confirmation.usedAt?.toTimestamp()
        }
    }

    override suspend fun findForUpdate(tokenHash: String): CommandConfirmation? =
        CommandConfirmationsTable.selectAll().where { CommandConfirmationsTable.tokenHash eq tokenHash }
            .forUpdate()
            .singleOrNull()
            ?.let { row ->
                CommandConfirmation(
                    tokenHash = row[CommandConfirmationsTable.tokenHash],
                    userId = row[CommandConfirmationsTable.userId].toString(),
                    target = row[CommandConfirmationsTable.target],
                    payloadHash = row[CommandConfirmationsTable.payloadHash],
                    expiresAt = row[CommandConfirmationsTable.expiresAt].toMillis(),
                    usedAt = row[CommandConfirmationsTable.usedAt]?.toMillis(),
                )
            }

    override suspend fun markUsed(tokenHash: String, at: Long) {
        CommandConfirmationsTable.update({ CommandConfirmationsTable.tokenHash eq tokenHash }) {
            it[usedAt] = at.toTimestamp()
        }
    }
}
