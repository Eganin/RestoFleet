package ru.restofleet.server.domain.provisioning.usecase

import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.BrokerAccounts
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.provisioning.BrokerSyncReport
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Outcome

/**
 * CLI `dynsec-sync` (FR-BR-04, 05, реш. 650): идемпотентная сверка DynSec с БД — роль каждого ресторана, роль
 * ресторана у каждого активного устройства, выведенные — отключены. Нужна стенду с 5 000 устройств и VPS после
 * восстановления брокера; отказ одной операции не останавливает сверку.
 */
class SyncBrokerAccounts(
    private val restaurants: RestaurantRepository,
    private val devices: DeviceRepository,
    private val broker: BrokerAccounts,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(): BrokerSyncReport {
        var failures = 0
        val all = tx.inTransaction { restaurants.list() }
        all.forEach { if (broker.ensureRestaurantRole(it.id) is Outcome.Failure) failures++ }
        var active = 0
        var disabled = 0
        var offset = 0L
        do {
            val page = tx.inTransaction { devices.list(DeviceFilter(), PageRequest.of(PAGE, offset)) }
            page.forEach { device ->
                val result = if (device.isDecommissioned) {
                    broker.disableDevice(device.id).also { disabled++ }
                } else {
                    broker.addRestaurantRole(device.id, device.restaurantId).also { active++ }
                }
                if (result is Outcome.Failure) failures++
            }
            offset += page.size
        } while (page.size == PAGE)
        return BrokerSyncReport(all.size, active, disabled, failures)
    }

    private companion object {
        const val PAGE = PageRequest.MAX_LIMIT
    }
}
