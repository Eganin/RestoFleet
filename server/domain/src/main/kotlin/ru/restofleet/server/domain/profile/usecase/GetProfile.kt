package ru.restofleet.server.domain.profile.usecase

import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.shared.kernel.Outcome

/** `GET /param-profiles/{scope}/{ref}`: слоя нет — 404. */
class GetProfile(
    private val profiles: ParamProfileRepository,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(key: ProfileKey): Outcome<ParamProfile, ServerError> =
        tx.inTransaction { profiles.find(key) }?.let { Outcome.Success(it) }
            ?: Outcome.Failure(ServerError.NotFound("profile", "${key.scope.code}/${key.ref}"))
}
