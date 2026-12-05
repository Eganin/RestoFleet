package ru.restofleet.console.feature.profiles.ui.api

import ru.restofleet.console.feature.profiles.domain.ProfileRef

interface IProfilesRouter {
    /** Открыть редактор слоя; [title] — подпись для заголовка («Роль · Кухня»). */
    fun openEditor(ref: ProfileRef, title: String)
}
