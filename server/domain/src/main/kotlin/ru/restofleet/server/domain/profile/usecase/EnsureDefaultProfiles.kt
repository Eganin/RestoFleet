package ru.restofleet.server.domain.profile.usecase

import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.server.domain.shadow.DesiredDefaults
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.shadow.ShadowLayer

/**
 * Первый старт (реш. 618, 653): умолчания ролей из конфигурации ([DesiredDefaults], П) становятся профилями
 * `role/<роль>`, если профиля роли ещё нет. Повторный запуск ничего не меняет. Возвращает число созданных.
 */
class EnsureDefaultProfiles(
    private val profiles: ParamProfileRepository,
    private val defaults: DesiredDefaults,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(): Int = tx.inTransaction {
        defaults.all().count { (role, document) ->
            val key = ProfileKey(ProfileScope.ROLE, role.code)
            if (profiles.find(key) != null) {
                false
            } else {
                profiles.upsert(ParamProfile(key, ShadowLayer(document), 1, clock.nowMillis(), SYSTEM))
                true
            }
        }
    }

    private companion object {
        const val SYSTEM = "system"
    }
}
