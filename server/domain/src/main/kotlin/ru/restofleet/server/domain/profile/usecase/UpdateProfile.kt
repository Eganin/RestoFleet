package ru.restofleet.server.domain.profile.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.BackgroundJobs
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.profile.DesiredRecompute
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileArea
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowKeys
import ru.restofleet.shared.shadow.ShadowLayer

/**
 * `PUT /param-profiles/{scope}/{ref}` (FR-BE-22, 23, реш. 618, 772, 773): в одной транзакции — проверка области,
 * версии (`expectedVersion`, 0 — новый; иначе 409), итога **каждого** устройства области и типового устройства каждой
 * роли с новым слоем ([DesiredRecompute.validate]: ошибка — 422, `field` — путь в документе; RV-19), атомарная запись
 * с проверкой версии (параллельная правка — 409; RV-15) и аудит. После commit пересчёт `desired` области идёт в фоне
 * пачками отдельных транзакций с публикацией retained и `shadow_changed` ([DesiredRecompute.apply]; RV-16).
 */
@Suppress("LongParameterList")
class UpdateProfile(
    private val profiles: ParamProfileRepository,
    private val area: ProfileArea,
    private val recompute: DesiredRecompute,
    private val jobs: BackgroundJobs,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        key: ProfileKey,
        layer: ShadowLayer,
        expectedVersion: Long,
        actor: AuditActor,
    ): Outcome<ParamProfile, ServerError> {
        val clean = ShadowLayer(ShadowDocument(layer.document.fields - ShadowKeys.METADATA), layer.removed)
        val result = tx.transactional<ParamProfile, ServerError> {
            area.check(key)?.let { return@transactional Outcome.Failure(it) }
            val conflict = ServerError.Conflict("version_mismatch")
            if ((profiles.find(key)?.version ?: 0L) != expectedVersion) return@transactional Outcome.Failure(conflict)
            recompute.validate(key, clean)?.let { return@transactional Outcome.Failure(it) }
            val saved = ParamProfile(key, clean, expectedVersion + 1, clock.nowMillis(), actor.login)
            if (!profiles.saveVersioned(saved, expectedVersion)) return@transactional Outcome.Failure(conflict)
            audit.record(
                actor, AuditActions.PROFILE_UPDATE, AuditObjects.PROFILE, "${key.scope.code}/${key.ref}",
                "Профиль ${key.scope.code}/${key.ref}: версия ${saved.version}",
                ShadowDocument(clean.document.fields),
            )
            Outcome.Success(saved)
        }
        if (result is Outcome.Success) jobs.launch("profile ${key.scope.code}/${key.ref}") { recompute.apply(key) }
        return result
    }
}
