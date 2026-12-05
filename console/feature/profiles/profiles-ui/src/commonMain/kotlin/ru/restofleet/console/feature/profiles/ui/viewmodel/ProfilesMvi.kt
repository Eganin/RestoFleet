package ru.restofleet.console.feature.profiles.ui.viewmodel

import androidx.compose.runtime.Immutable
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.mvi.contract.MviAction
import ru.restofleet.console.core.mvi.contract.MviEffect
import ru.restofleet.console.core.mvi.contract.MviIntent
import ru.restofleet.console.core.mvi.contract.MviState
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileTree

data class ProfilesSession(
    val tree: ProfileTree? = null,
    val query: String = "",
    val selected: ProfileRef? = null,
    val loading: Boolean = true,
    val error: ConsoleError? = null,
) : MviState

sealed interface ProfilesIntent : MviIntent {
    sealed interface User : ProfilesIntent {
        data class Open(val ref: ProfileRef) : User
        data class SearchChanged(val query: String) : User
        data object Refresh : User
    }
}

sealed interface ProfilesAction : MviAction {
    data object LoadStarted : ProfilesAction
    data class Loaded(val tree: ProfileTree) : ProfilesAction
    data class LoadFailed(val error: ConsoleError) : ProfilesAction
    data class QueryChanged(val query: String) : ProfilesAction
    data class Selected(val ref: ProfileRef) : ProfilesAction
}

sealed interface ProfilesEffect : MviEffect {
    data class ShowMessage(val text: String) : ProfilesEffect
}

@Immutable
data class NodeUi(val ref: ProfileRef, val title: String, val subtitle: String?, val hasLayer: Boolean, val selected: Boolean)

@Immutable
data class ProfilesUiState(
    val global: NodeUi,
    val roles: List<NodeUi>,
    val restaurants: List<NodeUi>,
    val query: String,
    val loading: Boolean,
    val errorText: String?,
)
