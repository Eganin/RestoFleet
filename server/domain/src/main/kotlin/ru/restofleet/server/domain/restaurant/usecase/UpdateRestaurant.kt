package ru.restofleet.server.domain.restaurant.usecase

import ru.restofleet.server.domain.restaurant.auditFields
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.BackgroundJobs
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.profile.DesiredRecompute
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantDraft
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantPatch
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.server.domain.restaurant.RestaurantRules
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/**
 * Частичное изменение ресторана (FR-BE-01). Новый `code`, занятый другим рестораном, — [ServerError.Conflict].
 * Рабочие часы и пояс входят в публикуемый `desired` устройств ресторана (реш. 653): при их изменении после commit
 * пересчитывается область `restaurant/<id>` в фоне (RV-14, реш. 772).
 */
@Suppress("LongParameterList")
class UpdateRestaurant(
    private val restaurants: RestaurantRepository,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
    private val clock: Clock,
    private val recompute: DesiredRecompute,
    private val jobs: BackgroundJobs,
) {
    suspend operator fun invoke(
        id: RestaurantId,
        patch: RestaurantPatch,
        actor: AuditActor = AuditActor.SYSTEM,
    ): Outcome<Restaurant, ServerError> {
        var scheduleChanged = false
        val result = tx.transactional<Restaurant, ServerError> {
            val current = restaurants.findById(id)
                ?: return@transactional Outcome.Failure(ServerError.NotFound("restaurant", id.value))
            val draft = RestaurantRules.normalize(
                RestaurantDraft(
                    code = current.code,
                    name = patch.name ?: current.name,
                    city = patch.city ?: current.city,
                    address = patch.address ?: current.address,
                    timezone = patch.timezone ?: current.timezone,
                    workHours = if (patch.clearWorkHours) null else patch.workHours ?: current.workHours,
                ),
            )
            val invalid = RestaurantRules.validate(draft)
            when {
                invalid != null -> Outcome.Failure(invalid)
                else -> {
                    val updated = current.copy(
                        name = draft.name,
                        city = draft.city,
                        address = draft.address,
                        timezone = draft.timezone,
                        workHours = draft.workHours,
                        updatedAt = clock.nowMillis(),
                    )
                    restaurants.update(updated)
                    scheduleChanged = updated.workHours != current.workHours || updated.timezone != current.timezone
                    val changes = AuditTrail.diff(current.auditFields(), updated.auditFields())
                    if (!changes.isEmpty) {
                        audit.record(
                            actor, AuditActions.RESTAURANT_UPDATE, AuditObjects.RESTAURANT, id.value,
                            "Ресторан ${updated.code}: ${changes.fields.keys.joinToString()}", changes,
                        )
                    }
                    Outcome.Success(updated)
                }
            }
        }
        if (result is Outcome.Success && scheduleChanged) {
            val key = ProfileKey(ProfileScope.RESTAURANT, id.value)
            jobs.launch("restaurant ${id.value} work hours") { recompute.apply(key) }
        }
        return result
    }
}
