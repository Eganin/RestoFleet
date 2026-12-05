package ru.restofleet.server.domain.profile.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.MessagePublisher
import ru.restofleet.server.domain.profile.DesiredResolver
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileArea
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.realtime.EventBus
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.shadow.DesiredRules
import ru.restofleet.server.domain.shadow.DesiredState
import ru.restofleet.server.domain.shadow.ShadowRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowKeys
import ru.restofleet.shared.shadow.ShadowLayer

/**
 * `PUT /param-profiles/{scope}/{ref}` (FR-BE-22, 23, реш. 618): слой с проверкой версии (`expectedVersion`, 0 — новый;
 * иначе 409), затем в той же транзакции пересчёт `desired` всех активных устройств области пачками по 500: новая
 * версия — только если документ изменился; итог каждого устройства проходит [DesiredRules] — ошибка откатывает всё
 * (`field` — путь в документе). После commit — публикация retained и событие `shadow_changed`.
 */
@Suppress("LongParameterList")
class UpdateProfile(
    private val profiles: ParamProfileRepository,
    private val area: ProfileArea,
    private val resolver: DesiredResolver,
    private val shadows: ShadowRepository,
    private val publisher: MessagePublisher,
    private val bus: EventBus,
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
        val changed = mutableListOf<Pair<Device, DesiredState>>()
        val result = tx.transactional<ParamProfile, ServerError> {
            area.check(key)?.let { return@transactional Outcome.Failure(it) }
            val current = profiles.find(key)
            if ((current?.version ?: 0L) != expectedVersion) {
                return@transactional Outcome.Failure(ServerError.Conflict("version_mismatch"))
            }
            val now = clock.nowMillis()
            val saved = ParamProfile(key, clean, expectedVersion + 1, now, actor.login)
            profiles.upsert(saved)
            var invalid: ServerError? = null
            area.forEachBatch(key) { batch ->
                batch.forEach { device ->
                    if (invalid == null) invalid = recompute(device, now, changed)
                }
            }
            invalid?.let { return@transactional Outcome.Failure(it) }
            audit.record(
                actor, AuditActions.PROFILE_UPDATE, AuditObjects.PROFILE, "${key.scope.code}/${key.ref}",
                "Профиль ${key.scope.code}/${key.ref}: версия ${saved.version}, устройств ${changed.size}",
                ShadowDocument(clean.document.fields),
            )
            Outcome.Success(saved)
        }
        if (result is Outcome.Success) {
            changed.forEach { (device, state) ->
                publisher.publishDesired(device.id, state)
                bus.publish(RealtimeEvent.ShadowChanged(device.id, device.restaurantId, state.version))
            }
        }
        return result
    }

    private suspend fun recompute(
        device: Device,
        now: Long,
        changed: MutableList<Pair<Device, DesiredState>>,
    ): ServerError? {
        val desired = resolver.resolve(device).published
        val invalid = DesiredRules.validate(desired)?.let { ServerError.Validation("document.${it.field}", it.reason) }
        val shadow = if (invalid == null) shadows.findForUpdate(device.id) else null
        if (shadow != null && shadow.desired != desired) {
            val version = shadow.desiredVersion + 1
            shadows.updateDesired(device.id, desired, version, now)
            changed += device to DesiredState(version, desired)
        }
        return invalid
    }
}
