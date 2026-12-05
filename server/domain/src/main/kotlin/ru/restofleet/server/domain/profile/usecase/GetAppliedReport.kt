package ru.restofleet.server.domain.profile.usecase

import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.device.DeviceStatus
import ru.restofleet.server.domain.profile.AppliedReport
import ru.restofleet.server.domain.profile.PendingDevice
import ru.restofleet.server.domain.profile.PendingReasons
import ru.restofleet.server.domain.profile.ProfileArea
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.shadow.ShadowRepository
import ru.restofleet.shared.kernel.Outcome

/**
 * «Применено X из Y» (реш. 618, 640): X — активные устройства области с `reported.appliedVersion = desired.version` и
 * пустой `delta`; остальные — в `pending` с причиной (офлайн, не применило, `delta`, ошибки применения).
 */
class GetAppliedReport(
    private val area: ProfileArea,
    private val shadows: ShadowRepository,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(key: ProfileKey): Outcome<AppliedReport, ServerError> = tx.transactional {
        area.check(key)?.let { return@transactional Outcome.Failure(it) }
        var total = 0
        val pending = mutableListOf<PendingDevice>()
        val errors = sortedSetOf<String>()
        area.forEachBatch(key) { batch ->
            batch.forEach { device ->
                total++
                val shadow = shadows.find(device.id)
                errors += shadow?.errors.orEmpty()
                val reason = when {
                    shadow == null || (shadow.reportedVersion ?: 0) < shadow.desiredVersion ->
                        if (device.status == DeviceStatus.ONLINE) PendingReasons.NOT_APPLIED else PendingReasons.OFFLINE
                    shadow.errors.isNotEmpty() -> PendingReasons.ERRORS
                    !shadow.delta.isEmpty -> PendingReasons.DELTA
                    else -> null
                }
                reason?.let { pending += PendingDevice(device, it) }
            }
        }
        Outcome.Success(AppliedReport(total - pending.size, total, pending, errors.toList()))
    }
}
