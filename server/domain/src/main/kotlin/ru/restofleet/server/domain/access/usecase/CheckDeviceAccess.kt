package ru.restofleet.server.domain.access.usecase

import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/**
 * Устройство в области пользователя (реш. 612): у наблюдателя чужое устройство — [ServerError.NotFound], как
 * несуществующее (существование не раскрывается). Для [RestaurantScope.All] БД не читается — дальше маршрут сам
 * отвечает 404 на отсутствующее.
 */
class CheckDeviceAccess(
    private val devices: DeviceRepository,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(id: DeviceId, scope: RestaurantScope): Outcome<Unit, ServerError> {
        if (scope == RestaurantScope.All) return Outcome.Success(Unit)
        val device = tx.inTransaction { devices.findById(id) }
        return if (device != null && scope.allows(device.restaurantId)) {
            Outcome.Success(Unit)
        } else {
            Outcome.Failure(ServerError.NotFound("device", id.value))
        }
    }
}
