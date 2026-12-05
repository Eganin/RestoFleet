package ru.restofleet.server.domain.device

import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.command.Command
import ru.restofleet.server.domain.command.GroupCommand
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.shadow.DesiredState
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/**
 * Учётки устройств в брокере (Mosquitto Dynamic Security, FR-BR-04): клиент с `clientid = deviceId` и ролью
 * `device` (P5, P6). Все операции идемпотентны там, где это возможно: удаление и отключение отсутствующего клиента —
 * успех.
 */
interface BrokerAccounts {
    /** Клиент `clientid = deviceId` с ролями `device` и `rest-<restaurantId>` (подписка на broadcast, реш. 614). */
    suspend fun createDevice(
        id: DeviceId,
        password: String,
        restaurantId: RestaurantId,
    ): Outcome<Unit, ServerError.BrokerUnavailable>

    /**
     * Роль ресторана `rest-<id>` (FR-BR-04, 05): подписка и получение `rf/v1/rest/<id>/broadcast`, публикации нет.
     * Идемпотентно: существующая роль и её ACL — не ошибка.
     */
    suspend fun ensureRestaurantRole(restaurantId: RestaurantId): Outcome<Unit, ServerError.BrokerUnavailable>

    /** Выдать устройству роль ресторана (сверка `dynsec-sync`); уже выданная — не ошибка. */
    suspend fun addRestaurantRole(
        id: DeviceId,
        restaurantId: RestaurantId,
    ): Outcome<Unit, ServerError.BrokerUnavailable>

    /** Снять роль ресторана (вывод устройства); отсутствующая — не ошибка. */
    suspend fun removeRestaurantRole(
        id: DeviceId,
        restaurantId: RestaurantId,
    ): Outcome<Unit, ServerError.BrokerUnavailable>

    /** Отключает учётку и разрывает текущую сессию (FR-BE-04). */
    suspend fun disableDevice(id: DeviceId): Outcome<Unit, ServerError.BrokerUnavailable>

    /** Компенсация неудачного провижининга. */
    suspend fun deleteDevice(id: DeviceId): Outcome<Unit, ServerError.BrokerUnavailable>
}

/** Публикация в брокер от имени бэкенда (QoS 1). Вызывается только после commit транзакции (P10). */
interface MessagePublisher {
    /** `rf/v1/dev/{id}/shadow/desired`, retained (FR-BE-21). */
    suspend fun publishDesired(id: DeviceId, desired: DesiredState): Outcome<Unit, ServerError.BrokerUnavailable>

    /** Очистка retained `desired` и `status` пустым payload (P8, вывод из эксплуатации). */
    suspend fun clearRetained(id: DeviceId): Outcome<Unit, ServerError.BrokerUnavailable>

    /**
     * `rf/v1/dev/{id}/cmd/req` с `Response Topic` = свой `cmd/res`, `Correlation Data` = `cmdId` и
     * `Message Expiry Interval` до [Command.expiresAt] (FR-BE-40).
     */
    suspend fun publishCommand(command: Command): Outcome<Unit, ServerError.BrokerUnavailable>

    /**
     * Групповая команда — **одна** публикация в `rf/v1/rest/{id}/broadcast` (QoS 1, Message Expiry до [expiresAt],
     * реш. 614); устройства отвечают на свои `cmd/res`.
     */
    suspend fun publishGroupCommand(group: GroupCommand, expiresAt: Long): Outcome<Unit, ServerError.BrokerUnavailable>
}
