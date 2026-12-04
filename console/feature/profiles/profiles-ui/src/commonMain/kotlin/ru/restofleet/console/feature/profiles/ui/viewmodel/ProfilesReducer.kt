package ru.restofleet.console.feature.profiles.ui.viewmodel

import ru.restofleet.console.core.mvi.Reducer

class ProfilesReducer : Reducer<ProfilesAction, ProfilesSession> {
    override fun reduce(action: ProfilesAction, state: ProfilesSession): ProfilesSession = when (action) {
        ProfilesAction.LoadStarted -> state.copy(loading = state.tree == null, error = null)
        is ProfilesAction.Loaded -> state.copy(tree = action.tree, loading = false, error = null)
        is ProfilesAction.LoadFailed -> state.copy(loading = false, error = action.error)
        is ProfilesAction.QueryChanged -> state.copy(query = action.query)
        is ProfilesAction.Selected -> state.copy(selected = action.ref)
    }
}
