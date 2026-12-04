package ru.restofleet.console.feature.commands.ui.group

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.commands.domain.AvailableCommands
import ru.restofleet.console.feature.commands.domain.CommandState
import ru.restofleet.console.feature.commands.domain.GROUP_COMMAND_TYPES
import ru.restofleet.console.feature.commands.domain.GroupCommand
import ru.restofleet.console.feature.commands.domain.GroupRole
import ru.restofleet.console.feature.commands.domain.confirmationMatches
import ru.restofleet.console.feature.commands.ui.viewmodel.mapper.CommandTexts

class GroupUiStateMapper {
    fun map(s: GroupSession): GroupUiState {
        val missing = (s.error as? ConsoleError.InvalidInput)?.field
        return GroupUiState(
            visible = s.canGroup,
            title = "Команда устройствам ресторана",
            types = GROUP_COMMAND_TYPES.map { type ->
                val denied = AvailableCommands.denial(type, s.canGroup, s.canDangerous)
                TypeOptionUi(type, CommandTexts.title(type), type == s.type, denied == null, CommandTexts.reason(denied))
            },
            fields = s.type.params.map { GroupFieldUi(it, CommandTexts.label(it), s.params[it].orEmpty()) },
            roles = GroupRole.entries.map { RoleOptionUi(it, roleTitle(it), it in s.roles) },
            targetText = if (s.roles.isEmpty()) "Всем устройствам «${s.restaurantName}»" else "Устройствам «${s.restaurantName}»: " +
                GroupRole.entries.filter { it in s.roles }.joinToString(", ") { roleTitle(it).lowercase() },
            canSend = s.canGroup && !s.sending && s.confirm == null,
            sending = s.sending,
            progress = s.group?.let(::progress),
            errorText = s.error?.let { errorText(it, missing) },
            confirm = s.confirm?.let {
                GroupConfirmUi(
                    "Подтвердить: ${it.confirmation.summary}", s.confirmName, s.confirmInput,
                    !s.sending && confirmationMatches(s.confirmInput, s.confirmName),
                )
            },
        )
    }

    private fun progress(g: GroupCommand): ProgressUi {
        val done = g.total - g.pending
        val parts = listOfNotNull(
            "выполнено ${g.count(CommandState.Succeeded)} из ${g.total}",
            g.count(CommandState.Failed).takeIf { it > 0 }?.let { "ошибок $it" },
            g.count(CommandState.Unsupported).takeIf { it > 0 }?.let { "не поддерживают $it" },
            g.count(CommandState.Expired).takeIf { it > 0 }?.let { "не дошло $it" },
            g.pending.takeIf { it > 0 }?.let { "в пути $it" },
        )
        return ProgressUi(
            text = if (g.total == 0) "Подходящих устройств нет" else parts.joinToString(" · "),
            fraction = if (g.total == 0) 1f else done.toFloat() / g.total,
            finished = g.finished,
        )
    }

    private fun roleTitle(r: GroupRole) = when (r) {
        GroupRole.Kitchen -> "Кухня"
        GroupRole.Hall -> "Зал"
        GroupRole.Assembly -> "Сборка"
    }

    private fun errorText(e: ConsoleError, missing: String?): String = when {
        missing != null -> "Заполните поле «${CommandTexts.label(missing)}»"
        e == ConsoleError.Network -> "Нет связи с сервером"
        e == ConsoleError.Forbidden -> "Недостаточно прав для групповой команды"
        e == ConsoleError.NotFound -> "Ресторан не найден"
        e is ConsoleError.Conflict && e.reason == CONFIRMATION_INVALID ->
            "Подтверждение недействительно или истекло. Отправьте команду заново."
        e is ConsoleError.Conflict -> "Команда не принята: ${e.reason ?: "конфликт"}"
        e is ConsoleError.Validation -> "Сервер отклонил параметры: ${e.message}"
        else -> "Не удалось отправить команду"
    }

    private companion object {
        const val CONFIRMATION_INVALID = "confirmation_invalid"
    }
}
