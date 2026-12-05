package ru.restofleet.console.feature.commands.domain

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/** Роль устройства для фильтра групповой команды; пустой выбор — все роли ресторана. */
enum class GroupRole(val wire: String) {
    Kitchen("kitchen"),
    Hall("hall"),
    Assembly("assembly"),
}

/** Типы, доступные группе: Device Owner-команды неподходящим устройствам вернут `unsupported`; киоск с параметрами — нет. */
val GROUP_COMMAND_TYPES: List<CommandType> = listOf(
    CommandType.Ping,
    CommandType.ShowMessage,
    CommandType.CollectDiagnostics,
    CommandType.LaunchApp,
    CommandType.Reboot,
    CommandType.UnlockTask,
)

/** Групповая команда (FR-BE-42): [counts] — число устройств по статусам, [total] — всего подходящих устройств. */
data class GroupCommand(
    val id: String,
    val restaurantId: String,
    val type: String,
    val roles: List<String>,
    val createdAt: Long,
    val total: Int,
    val counts: Map<String, Int>,
) {
    fun count(state: CommandState): Int = counts[state.wire] ?: 0

    /** Не дошло до итога: в очереди или доставлено. */
    val pending: Int get() = count(CommandState.Queued) + count(CommandState.Delivered)

    val finished: Boolean get() = pending == 0
}

data class GroupCommandRequest(
    val restaurantId: String,
    val type: CommandType,
    val params: Map<String, String>,
    val roles: Set<GroupRole>,
)

interface GroupCommandsRepository {
    suspend fun send(request: GroupCommandRequest, confirmToken: String?): Outcome<Dispatch<GroupCommand>, ConsoleError>

    suspend fun progress(id: String): Outcome<GroupCommand, ConsoleError>
}

/** Команда всем подходящим устройствам ресторана; опасная требует подтверждения, как одиночная. */
class SendGroupCommand(private val repository: GroupCommandsRepository) {
    suspend operator fun invoke(
        restaurantId: String,
        type: CommandType,
        params: Map<String, String>,
        roles: Set<GroupRole>,
        confirmToken: String? = null,
    ): Outcome<Dispatch<GroupCommand>, ConsoleError> = when {
        type !in GROUP_COMMAND_TYPES -> Outcome.Failure(ConsoleError.InvalidInput("type", "unsupported"))
        else -> when (val clean = cleanParams(type, params)) {
            is Outcome.Failure -> clean
            is Outcome.Success -> repository.send(GroupCommandRequest(restaurantId, type, clean.value, roles), confirmToken)
        }
    }
}

/** Опрос прогресса раз в 2 с до 60 с, пока есть неоконченные; ошибка одного запроса опрос не прерывает. */
class TrackGroupCommand(private val repository: GroupCommandsRepository, private val clock: Clock) {
    operator fun invoke(id: String): Flow<GroupCommand> = flow {
        val deadline = clock.nowMillis() + TIMEOUT_MS
        while (true) {
            val group = (repository.progress(id) as? Outcome.Success)?.value
            if (group != null) emit(group)
            if (group?.finished == true || clock.nowMillis() >= deadline) break
            delay(INTERVAL_MS)
        }
    }

    companion object {
        const val INTERVAL_MS = 2_000L
        const val TIMEOUT_MS = 60_000L
    }
}
