package ru.restofleet.server.domain.restaurant.usecase

import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.DeviceCounts
import ru.restofleet.server.domain.device.FleetQueries

/** Устройства по ресторанам для списка и карточки (`devicesTotal`, `devicesOnline`; заявка B, реш. 655). */
class GetRestaurantDeviceCounts(
    private val fleet: FleetQueries,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(): DeviceCounts = tx.inTransaction { fleet.counts(offlineSince = 0) }
}
