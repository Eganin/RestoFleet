package ru.restofleet.server.domain.profile.usecase

import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileScope

/** `GET /param-profiles?scope=`: сохранённые слои (профили ролей появляются при первом старте, реш. 653). */
class ListProfiles(
    private val profiles: ParamProfileRepository,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(scope: ProfileScope? = null): List<ParamProfile> =
        tx.inTransaction { profiles.list(scope) }
}
