package ru.restofleet.console.feature.commands.ui.viewmodel.mapper

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.designsystem.StatusTone
import ru.restofleet.console.feature.commands.domain.AvailableCommands
import ru.restofleet.console.feature.commands.domain.CommandRecord
import ru.restofleet.console.feature.commands.domain.CommandState
import ru.restofleet.console.feature.commands.domain.confirmationMatches
import ru.restofleet.console.feature.commands.ui.viewmodel.mapper.CommandTexts.label
import ru.restofleet.console.feature.commands.ui.viewmodel.mapper.CommandTexts.reason
import ru.restofleet.console.feature.commands.ui.viewmodel.mapper.CommandTexts.subtitle
import ru.restofleet.console.feature.commands.ui.viewmodel.mapper.CommandTexts.title
import ru.restofleet.console.feature.commands.ui.viewmodel.CommandRowUi
import ru.restofleet.console.feature.commands.ui.viewmodel.ConfirmUi
import ru.restofleet.console.feature.commands.ui.viewmodel.PendingConfirm
import ru.restofleet.console.feature.commands.ui.viewmodel.CommandsSession
import ru.restofleet.console.feature.commands.ui.viewmodel.CommandsUiState
import ru.restofleet.console.feature.commands.ui.viewmodel.FieldUi
import ru.restofleet.console.feature.commands.ui.viewmodel.SpecUi

class CommandsUiStateMapper(private val available: AvailableCommands = AvailableCommands()) {
    fun map(s: CommandsSession): CommandsUiState {
        val missing = (s.sendError as? ConsoleError.InvalidInput)?.field
        return CommandsUiState(
            specs = available.withRights(s.specs, s.canSend, s.canSendDangerous)
                .map { SpecUi(it.type, title(it.type), subtitle(it.type), it.enabled, reason(it.disabled)) },
            history = s.history.map(::row),
            loading = s.loading,
            errorText = s.error?.let { text(it) },
            formTitle = s.form?.let(::title),
            fields = s.form?.params.orEmpty().map { FieldUi(it, label(it), s.inputs[it].orEmpty(), it == missing) },
            sending = s.sending,
            confirm = s.confirm?.let { confirmUi(s, it) },
            sendErrorText = s.sendError?.takeIf { it !is ConsoleError.InvalidInput }?.let { text(it) }
                ?: missing?.let { "Заполните поле «${label(it)}»" },
        )
    }

    private fun confirmUi(s: CommandsSession, pending: PendingConfirm): ConfirmUi {
        val name = s.device?.name.orEmpty()
        return ConfirmUi(
            title = "Подтвердить: ${pending.confirmation.summary}",
            expectedName = name,
            input = s.confirmInput,
            canConfirm = !s.sending && confirmationMatches(s.confirmInput, name),
            sending = s.sending,
        )
    }

    private fun row(r: CommandRecord): CommandRowUi {
        val delivered = r.deliveredAt?.let { "delivered ${seconds(it - r.createdAt)}" }
        val done = when (r.state) {
            CommandState.Queued, CommandState.Delivered -> null
            CommandState.Expired -> "expired"
            else -> "${r.state.wire}${r.finishedAt?.let { " " + seconds(it - r.createdAt) }.orEmpty()}"
        }
        val reason = r.reason?.takeIf { r.state == CommandState.Failed || r.state == CommandState.Unsupported }
        val text = listOfNotNull(
            listOfNotNull(delivered, done).joinToString(" → ").takeIf { it.isNotEmpty() } ?: "в очереди",
            reason?.let(::reasonText),
        ).joinToString(" · ")
        return CommandRowUi(
            r.cmdId, r.type, text, r.state.wire,
            when (r.state) {
                CommandState.Succeeded -> StatusTone.Ok
                CommandState.Failed, CommandState.Unsupported -> StatusTone.Crit
                CommandState.Expired -> StatusTone.Warn
                else -> StatusTone.Off
            },
        )
    }

    private fun seconds(ms: Long): String {
        val tenths = (if (ms < 0) 0 else ms) / MS_PER_TENTH
        return "${tenths / TENTH}.${tenths % TENTH} с"
    }

    private fun reasonText(reason: String): String = when (reason) {
        "requires_device_owner" -> "нужен Device Owner"
        "kiosk_active" -> "включён киоск"
        else -> reason
    }





    private fun text(e: ConsoleError): String = when (e) {
        ConsoleError.Network -> "Нет связи с сервером"
        ConsoleError.Forbidden -> "Недостаточно прав"
        ConsoleError.NotFound -> "Устройство не найдено"
        is ConsoleError.Conflict ->
            if (e.reason == CONFIRMATION_INVALID) CONFIRM_TEXT else "Устройство не принимает команду: ${e.reason ?: "конфликт"}"
        is ConsoleError.Validation -> "Сервер отклонил параметры: ${e.message}"
        else -> "Не удалось выполнить"
    }

    private companion object {
        const val CONFIRMATION_INVALID = "confirmation_invalid"
        const val CONFIRM_TEXT = "Подтверждение недействительно или истекло. Отправьте команду заново."
        const val MS_PER_TENTH = 100L
        const val TENTH = 10L
    }
}
