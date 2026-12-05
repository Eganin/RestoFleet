package ru.restofleet.server.domain.shadow.usecase

import ru.restofleet.shared.shadow.ShadowMerge
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.realtime.EventBus
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.DesiredResolver
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.device.MessagePublisher
import ru.restofleet.server.domain.shadow.DefaultDesired
import ru.restofleet.server.domain.shadow.DesiredMerge
import ru.restofleet.server.domain.shadow.DesiredRules
import ru.restofleet.server.domain.shadow.Shadow
import ru.restofleet.server.domain.shadow.ShadowRepository
import ru.restofleet.server.domain.shadow.UpdatedShadow
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument

/**
 * `PUT /devices/{id}/shadow` (FR-BE-20, 21): [patch] накладывается на текущий `desired` (реш. 237), результат
 * проверяется [DesiredRules]; изменение повышает версию. Retained `desired` публикуется **после** commit; при отказе
 * брокера тень сохранена, `published = false`, повтор — при подключении устройства. Патч без изменений версию не
 * повышает, но публикуется снова.
 */
class UpdateDesired(
    private val devices: DeviceRepository,
    private val shadows: ShadowRepository,
    private val publisher: MessagePublisher,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
    private val clock: Clock,
    private val profiles: ParamProfileRepository,
    private val resolver: DesiredResolver,
    private val bus: EventBus,
) {
    suspend operator fun invoke(
        id: DeviceId,
        patch: ShadowDocument,
        actor: AuditActor = AuditActor.SYSTEM,
    ): Outcome<UpdatedShadow, ServerError> {
        var restaurantOf: RestaurantId? = null
        val outcome = tx.transactional<Shadow, ServerError> {
            val device = devices.findById(id)
                ?: return@transactional Outcome.Failure(ServerError.NotFound("device", id.value))
            restaurantOf = device.restaurantId
            if (device.isDecommissioned) {
                return@transactional Outcome.Failure(ServerError.DeviceDecommissioned(id.value))
            }
            val now = clock.nowMillis()
            val current = shadows.findForUpdate(id)
                ?: Shadow.initial(id, DefaultDesired.document, now).copy(desiredVersion = 0).also { shadows.insert(it) }
            val merged = DesiredMerge.merge(current.desired, patch)
            val invalid = DesiredRules.validate(merged)
            when {
                invalid != null -> Outcome.Failure(invalid)
                merged == current.desired && current.desiredVersion > 0 -> Outcome.Success(current)
                else -> {
                    val version = current.desiredVersion + 1
                    shadows.updateDesired(id, merged, version, now)
                    saveDeviceLayer(device, merged, now, actor)
                    audit.record(
                        actor, AuditActions.SHADOW_UPDATE, AuditObjects.DEVICE, id.value,
                        "desired устройства ${id.value}: версия $version", patch,
                    )
                    Outcome.Success(current.copy(desired = merged, desiredVersion = version, desiredUpdatedAt = now))
                }
            }
        }
        return when (outcome) {
            is Outcome.Failure -> outcome
            is Outcome.Success -> {
                val shadow = outcome.value
                val published = publisher.publishDesired(id, shadow.desiredState()) is Outcome.Success
                restaurantOf?.let { bus.publish(RealtimeEvent.ShadowChanged(id, it, shadow.desiredVersion)) }
                Outcome.Success(UpdatedShadow(shadow, published))
            }
        }
    }

    /**
     * Слой устройства (реш. 618): тело `PUT /devices/{id}/shadow` сохраняется как разница от нижних слоёв — консольная
     * фича `shadow` работает как в П, а пересчёт профиля не теряет правку устройства.
     */
    private suspend fun saveDeviceLayer(device: Device, desired: ShadowDocument, now: Long, actor: AuditActor) {
        val key = ProfileKey(ProfileScope.DEVICE, device.id.value)
        val lower = resolver.resolve(device, includeDevice = false).published
        val version = (profiles.find(key)?.version ?: 0) + 1
        profiles.upsert(ParamProfile(key, ShadowMerge.diff(lower, desired), version, now, actor.login))
    }
}
