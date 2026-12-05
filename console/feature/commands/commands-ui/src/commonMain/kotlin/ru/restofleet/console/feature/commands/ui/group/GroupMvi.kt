package ru.restofleet.console.feature.commands.ui.group

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.feature.commands.domain.CommandType
import ru.restofleet.console.feature.commands.domain.Confirmation
import ru.restofleet.console.feature.commands.domain.GroupCommand
import ru.restofleet.console.feature.commands.domain.GroupRole

/** Групповая команда ждёт подтверждения (токен сервера, реш. 613). */
data class GroupPending(val type: CommandType, val params: Map<String, String>, val roles: Set<GroupRole>, val confirmation: Confirmation)

data class GroupSession(
    val restaurantId: String,
    val restaurantName: String,
    val type: CommandType = CommandType.Ping,
    val params: Map<String, String> = emptyMap(),
    val roles: Set<GroupRole> = emptySet(),
    val sending: Boolean = false,
    val group: GroupCommand? = null,
    val error: ConsoleError? = null,
    val canGroup: Boolean = false,
    val canDangerous: Boolean = false,
    val confirm: GroupPending? = null,
    val confirmInput: String = "",
) : MviState {
    /** Что вводят для подтверждения: название ресторана, а если оно неизвестно (переход из аудита) — его id. */
    val confirmName: String get() = restaurantName.ifBlank { restaurantId }
}

sealed interface GroupIntent : MviIntent {
    sealed interface User : GroupIntent {
        data class SelectType(val type: CommandType) : User
        data class ParamChanged(val key: String, val value: String) : User
        data class ToggleRole(val role: GroupRole) : User
        data object Send : User
        data class ConfirmInputChanged(val text: String) : User
        data object ConfirmSend : User
        data object CancelConfirm : User
    }
}

sealed interface GroupAction : MviAction {
    data class TypeSelected(val type: CommandType) : GroupAction
    data class ParamChanged(val key: String, val value: String) : GroupAction
    data class RoleToggled(val role: GroupRole) : GroupAction
    data object SendStarted : GroupAction
    data class Progress(val group: GroupCommand) : GroupAction
    data class SendFailed(val error: ConsoleError) : GroupAction
    data class RightsChanged(val canGroup: Boolean, val canDangerous: Boolean) : GroupAction
    data class ConfirmRequested(val pending: GroupPending) : GroupAction
    data class ConfirmInputChanged(val text: String) : GroupAction
    data object ConfirmDismissed : GroupAction
}

sealed interface GroupEffect : MviEffect {
    data class ShowMessage(val text: String) : GroupEffect
}

@Immutable
data class TypeOptionUi(val type: CommandType, val title: String, val selected: Boolean, val enabled: Boolean, val reason: String?)

@Immutable
data class RoleOptionUi(val role: GroupRole, val title: String, val selected: Boolean)

@Immutable
data class GroupFieldUi(val key: String, val label: String, val value: String)

@Immutable
data class ProgressUi(val text: String, val fraction: Float, val finished: Boolean)

@Immutable
data class GroupConfirmUi(val title: String, val expectedName: String, val input: String, val canConfirm: Boolean)

@Immutable
data class GroupUiState(
    val visible: Boolean,
    val title: String,
    val types: List<TypeOptionUi>,
    val fields: List<GroupFieldUi>,
    val roles: List<RoleOptionUi>,
    val targetText: String,
    val canSend: Boolean,
    val sending: Boolean,
    val progress: ProgressUi?,
    val errorText: String?,
    val confirm: GroupConfirmUi?,
)
