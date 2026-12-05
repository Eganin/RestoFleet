package ru.restofleet.console.feature.commands.ui.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.commands.domain.AvailableCommands
import ru.restofleet.console.feature.commands.domain.CommandType
import ru.restofleet.console.feature.commands.domain.Dispatch
import ru.restofleet.console.feature.commands.domain.LoadCommandsOverview
import ru.restofleet.console.feature.commands.domain.RefreshHistory
import ru.restofleet.console.feature.commands.domain.SendCommand
import ru.restofleet.console.feature.commands.domain.TrackCommand
import ru.restofleet.console.feature.commands.domain.confirmationMatches
import ru.restofleet.console.feature.commands.ui.viewmodel.mapper.CommandsUiStateMapper
import ru.restofleet.shared.kernel.Outcome

/**
 * Команды устройству. Опасные (реш. 613) идут в два шага: первый запрос возвращает сводку и токен, пользователь
 * вводит имя устройства, второй запрос уходит с токеном. Токен живёт только в состоянии открытого диалога.
 */
class CommandsViewModel(
    private val deviceId: String,
    private val loadOverview: LoadCommandsOverview,
    private val refreshHistory: RefreshHistory,
    private val sendCommand: SendCommand,
    private val trackCommand: TrackCommand,
    observePermissions: ObservePermissions,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<CommandsSession, CommandsUiState, CommandsIntent, CommandsAction, CommandsEffect>(
    store = MviStore(CommandsSession(), CommandsReducer(), CommandsUiStateMapper()::map),
    scope = scope,
) {
    init {
        scope.launch {
            observePermissions().collect {
                reduce(CommandsAction.RightsChanged(it.has(Rights.COMMAND_SEND), it.has(Rights.COMMAND_SEND_DANGEROUS)))
            }
        }
        load()
    }

    override fun onIntent(intent: CommandsIntent) {
        when (intent) {
            is CommandsIntent.User.Select -> select(intent.type)
            is CommandsIntent.User.InputChanged -> reduce(CommandsAction.InputChanged(intent.key, intent.value))
            CommandsIntent.User.Submit -> state.form?.let { send(it, state.inputs, null) }
            CommandsIntent.User.CancelForm -> reduce(CommandsAction.FormCancelled)
            CommandsIntent.User.Refresh -> load()
            is CommandsIntent.User.ConfirmInputChanged -> reduce(CommandsAction.ConfirmInputChanged(intent.text))
            CommandsIntent.User.ConfirmSend -> confirm()
            CommandsIntent.User.CancelConfirm -> reduce(CommandsAction.ConfirmDismissed)
        }
    }

    private fun select(type: CommandType) {
        val spec = state.specs.firstOrNull { it.type == type } ?: return
        val denied = AvailableCommands.denial(type, state.canSend, state.canSendDangerous)
        if (!spec.enabled || denied != null || state.sending) return
        if (type.params.isEmpty()) send(type, emptyMap(), null) else reduce(CommandsAction.FormOpened(type))
    }

    private fun confirm() {
        val pending = state.confirm ?: return
        val expected = state.device?.name.orEmpty()
        if (state.sending || !confirmationMatches(state.confirmInput, expected)) return
        send(pending.type, pending.params, pending.confirmation.token)
    }

    private fun load() {
        reduce(CommandsAction.LoadStarted)
        scope.launch {
            when (val result = loadOverview(deviceId)) {
                is Outcome.Success -> reduce(CommandsAction.Loaded(result.value.device, result.value.specs, result.value.history))
                is Outcome.Failure -> reduce(CommandsAction.LoadFailed(result.error))
            }
        }
    }

    private fun send(type: CommandType, inputs: Map<String, String>, confirmToken: String?) {
        if (state.sending) return
        reduce(CommandsAction.SendStarted)
        scope.launch {
            when (val result = sendCommand(deviceId, type, inputs, confirmToken)) {
                is Outcome.Failure -> reduce(CommandsAction.SendFailed(result.error))
                is Outcome.Success -> when (val dispatch = result.value) {
                    is Dispatch.Accepted -> {
                        reduce(CommandsAction.SendSucceeded(dispatch.value))
                        track(dispatch.value.cmdId)
                    }
                    is Dispatch.NeedsConfirmation ->
                        reduce(CommandsAction.ConfirmRequested(PendingConfirm(type, inputs, dispatch.confirmation)))
                }
            }
        }
    }

    private fun track(cmdId: String) {
        scope.launch { trackCommand(cmdId).collect { reduce(CommandsAction.RecordUpdated(it)) } }
    }
}
