package ru.restofleet.server.domain.command.usecase

import ru.restofleet.server.domain.command.CommandRepository
import ru.restofleet.server.domain.command.GroupCommandRepository
import ru.restofleet.server.domain.command.GroupCommandView
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.shared.kernel.Outcome

/** `GET /group-commands/{id}` (реш. 614): группа и счётчики статусов её команд. */
class GetGroupCommand(
    private val groups: GroupCommandRepository,
    private val commands: CommandRepository,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(id: String): Outcome<GroupCommandView, ServerError> = tx.inTransaction {
        groups.find(id)?.let { group ->
            val members = commands.listByGroup(id)
            GroupCommandView(group, members.size, members.groupingBy { it.status }.eachCount())
        }
    }?.let { Outcome.Success(it) } ?: Outcome.Failure(ServerError.NotFound("group_command", id))
}
