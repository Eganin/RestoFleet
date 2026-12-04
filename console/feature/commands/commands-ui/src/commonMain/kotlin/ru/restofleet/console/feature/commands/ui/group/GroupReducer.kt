package ru.restofleet.console.feature.commands.ui.group

import ru.restofleet.console.core.mvi.Reducer

class GroupReducer : Reducer<GroupAction, GroupSession> {
    override fun reduce(action: GroupAction, state: GroupSession): GroupSession = when (action) {
        is GroupAction.TypeSelected -> state.copy(type = action.type, params = emptyMap(), error = null)
        is GroupAction.ParamChanged -> state.copy(params = state.params + (action.key to action.value), error = null)
        is GroupAction.RoleToggled ->
            state.copy(roles = if (action.role in state.roles) state.roles - action.role else state.roles + action.role)
        GroupAction.SendStarted -> state.copy(sending = true, error = null)
        is GroupAction.Progress -> state.copy(group = action.group, sending = false, confirm = null, confirmInput = "")
        // Токен одноразовый: после ошибки диалог закрывается
        is GroupAction.SendFailed -> state.copy(sending = false, error = action.error, confirm = null, confirmInput = "")
        is GroupAction.RightsChanged -> state.copy(canGroup = action.canGroup, canDangerous = action.canDangerous)
        is GroupAction.ConfirmRequested -> state.copy(sending = false, confirm = action.pending, confirmInput = "")
        is GroupAction.ConfirmInputChanged -> state.copy(confirmInput = action.text)
        GroupAction.ConfirmDismissed -> state.copy(confirm = null, confirmInput = "")
    }
}
