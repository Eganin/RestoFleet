package ru.restofleet.server.domain.profile.usecase

import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.profile.DesiredResolver
import ru.restofleet.server.domain.profile.ResolvedDesired
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/** `GET /devices/{id}/desired/resolved`: итоговый `desired` и вклад слоёв снизу вверх. */
class GetResolvedDesired(
    private val devices: DeviceRepository,
    private val resolver: DesiredResolver,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(id: DeviceId): Outcome<ResolvedDesired, ServerError> = tx.inTransaction {
        devices.findById(id)?.let { resolver.resolve(it) }
    }?.let { Outcome.Success(it) } ?: Outcome.Failure(ServerError.NotFound("device", id.value))
}
