package ru.restofleet.console.feature.profiles.ui.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.restofleet.console.core.mvi.BaseMviViewModel
import ru.restofleet.console.core.mvi.MviStore
import ru.restofleet.console.core.mvi.defaultViewModelScope
import ru.restofleet.console.feature.profiles.domain.LoadProfileTree
import ru.restofleet.console.feature.profiles.ui.api.IProfilesRouter
import ru.restofleet.console.feature.profiles.ui.viewmodel.mapper.ProfilesUiStateMapper
import ru.restofleet.shared.kernel.Outcome

/** Дерево профилей «Глобальный · Роли · Рестораны» (FR-CN-12): выбор слоя открывает редактор рядом. */
class ProfilesViewModel(
    private val loadTree: LoadProfileTree,
    private val router: IProfilesRouter,
    scope: CoroutineScope = defaultViewModelScope(),
) : BaseMviViewModel<ProfilesSession, ProfilesUiState, ProfilesIntent, ProfilesAction, ProfilesEffect>(
    store = MviStore(ProfilesSession(), ProfilesReducer(), ProfilesUiStateMapper()::map),
    scope = scope,
) {
    init {
        load()
    }

    override fun onIntent(intent: ProfilesIntent) {
        when (intent) {
            is ProfilesIntent.User.Open -> {
                reduce(ProfilesAction.Selected(intent.ref))
                router.openEditor(intent.ref, ProfilesUiStateMapper.title(intent.ref, state.tree))
            }
            is ProfilesIntent.User.SearchChanged -> reduce(ProfilesAction.QueryChanged(intent.query))
            ProfilesIntent.User.Refresh -> load()
        }
    }

    private fun load() {
        reduce(ProfilesAction.LoadStarted)
        scope.launch {
            when (val result = loadTree()) {
                is Outcome.Success -> reduce(ProfilesAction.Loaded(result.value))
                is Outcome.Failure -> reduce(ProfilesAction.LoadFailed(result.error))
            }
        }
    }
}
