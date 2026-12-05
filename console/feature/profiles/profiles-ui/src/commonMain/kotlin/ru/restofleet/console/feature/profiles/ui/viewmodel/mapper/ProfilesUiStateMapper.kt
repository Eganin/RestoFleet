package ru.restofleet.console.feature.profiles.ui.viewmodel.mapper

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileRoles
import ru.restofleet.console.feature.profiles.domain.ProfileScope
import ru.restofleet.console.feature.profiles.domain.ProfileTree
import ru.restofleet.console.feature.profiles.ui.viewmodel.NodeUi
import ru.restofleet.console.feature.profiles.ui.viewmodel.ProfilesSession
import ru.restofleet.console.feature.profiles.ui.viewmodel.ProfilesUiState

class ProfilesUiStateMapper {
    fun map(s: ProfilesSession): ProfilesUiState {
        val tree = s.tree
        fun node(ref: ProfileRef, title: String, subtitle: String?) =
            NodeUi(ref, title, subtitle, tree?.existing?.contains(ref) == true, s.selected == ref)
        val q = s.query.trim().lowercase()
        return ProfilesUiState(
            global = node(ProfileRef.GLOBAL, "Глобальный", "для всех устройств"),
            roles = ProfileRoles.ALL.map { node(ProfileRef(ProfileScope.Role, it.wire), "Роль · ${it.title}", null) },
            restaurants = tree?.restaurants.orEmpty()
                .filter { q.isEmpty() || q in it.name.lowercase() || q in it.code.lowercase() }
                .map { node(ProfileRef(ProfileScope.Restaurant, it.id), it.name, it.code) },
            query = s.query,
            loading = s.loading,
            errorText = s.error?.let { if (it == ConsoleError.Network) "Нет связи с сервером" else "Не удалось загрузить профили" },
        )
    }

    companion object {
        /** Подпись слоя для заголовка редактора. */
        fun title(ref: ProfileRef, tree: ProfileTree?): String = when (ref.scope) {
            ProfileScope.Global -> "Глобальный профиль"
            ProfileScope.Role -> "Роль · " + (ProfileRoles.ALL.firstOrNull { it.wire == ref.ref }?.title ?: ref.ref.orEmpty())
            ProfileScope.Restaurant -> "Ресторан · " + (tree?.restaurants?.firstOrNull { it.id == ref.ref }?.name ?: ref.ref.orEmpty())
            ProfileScope.Device -> "Устройство · ${ref.ref.orEmpty()}"
        }
    }
}
