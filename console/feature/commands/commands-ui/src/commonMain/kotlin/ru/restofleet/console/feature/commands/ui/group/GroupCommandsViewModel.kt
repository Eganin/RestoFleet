package ru.restofleet.console.feature.commands.ui.group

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
import ru.restofleet.console.feature.commands.domain.GroupRole
import ru.restofleet.console.feature.commands.domain.SendGroupCommand
import ru.restofleet.console.feature.commands.domain.TrackGroupCommand
import ru.restofleet.console.feature.commands.domain.confirmationMatches
import ru.restofleet.shared.kernel.Outcome

/**
 * «Команда устройствам ресторана» (FR-BE-42 в UI): тип, параметры, роли → одна команда всем подходящим устройствам,
 * прогресс по `GET /group-commands/{id}` каждые 2 с до 60 с. Опасная команда — с подтверждением по имени ресторана.
 */
class GroupCommandsViewModel(
    restaurantId: String,
    restaurantName: String,
    private val sendGroup: SendGroupCommand,
    private val trackGroup: TrackGroupCommand,
    observePermissions: ObservePermissions,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<GroupSession, GroupUiState, GroupIntent, GroupAction, GroupEffect>(
    store = MviStore(GroupSession(restaurantId, restaurantName), GroupReducer(), GroupUiStateMapper()::map),
    scope = scope,
) {
    init {
        scope.launch {
            observePermissions().collect {
                reduce(GroupAction.RightsChanged(it.has(Rights.COMMAND_GROUP), it.has(Rights.COMMAND_SEND_DANGEROUS)))
            }
        }
    }

    override fun onIntent(intent: GroupIntent) {
        when (intent) {
            is GroupIntent.User.SelectType -> if (allowed(intent.type)) reduce(GroupAction.TypeSelected(intent.type))
            is GroupIntent.User.ParamChanged -> reduce(GroupAction.ParamChanged(intent.key, intent.value))
            is GroupIntent.User.ToggleRole -> reduce(GroupAction.RoleToggled(intent.role))
            GroupIntent.User.Send -> send(state.type, state.params, state.roles, null)
            is GroupIntent.User.ConfirmInputChanged -> reduce(GroupAction.ConfirmInputChanged(intent.text))
            GroupIntent.User.ConfirmSend -> confirm()
            GroupIntent.User.CancelConfirm -> reduce(GroupAction.ConfirmDismissed)
        }
    }

    private fun allowed(type: CommandType) = AvailableCommands.denial(type, state.canGroup, state.canDangerous) == null

    private fun confirm() {
        val pending = state.confirm ?: return
        if (state.sending || !confirmationMatches(state.confirmInput, state.restaurantName)) return
        send(pending.type, pending.params, pending.roles, pending.confirmation.token)
    }

    private fun send(type: CommandType, params: Map<String, String>, roles: Set<GroupRole>, token: String?) {
        if (state.sending || !allowed(type)) return
        reduce(GroupAction.SendStarted)
        scope.launch {
            when (val result = sendGroup(state.restaurantId, type, params, roles, token)) {
                is Outcome.Failure -> reduce(GroupAction.SendFailed(result.error))
                is Outcome.Success -> when (val dispatch = result.value) {
                    is Dispatch.Accepted -> {
                        reduce(GroupAction.Progress(dispatch.value))
                        track(dispatch.value.id)
                    }
                    is Dispatch.NeedsConfirmation ->
                        reduce(GroupAction.ConfirmRequested(GroupPending(type, params, roles, dispatch.confirmation)))
                }
            }
        }
    }

    private fun track(id: String) {
        scope.launch { trackGroup(id).collect { reduce(GroupAction.Progress(it)) } }
    }
}
