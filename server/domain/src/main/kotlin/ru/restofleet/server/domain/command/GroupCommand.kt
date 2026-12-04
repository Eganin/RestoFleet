package ru.restofleet.server.domain.command

import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.shadow.ShadowDocument

/** Групповая команда ресторана (FR-BE-42, реш. 614): [roles] пусто — всем устройствам ресторана. */
data class GroupCommand(
    val id: String,
    val restaurantId: RestaurantId,
    val type: String,
    val params: ShadowDocument,
    val roles: Set<DeviceRole>,
    val createdBy: String,
    val createdAt: Long,
) {
    /** `cmdId` участника — как `GroupCommandIds` протокола. */
    fun cmdIdFor(deviceId: DeviceId): String = "$id:${deviceId.value}"
}

/** Заявка `POST /restaurants/{id}/commands`. */
data class GroupCommandRequest(
    val restaurantId: RestaurantId,
    val type: String,
    val params: ShadowDocument = ShadowDocument.EMPTY,
    val roles: Set<DeviceRole> = emptySet(),
    val ttlSec: Int = CommandRequest.DEFAULT_TTL_SEC,
)

/** Групповая команда с прогрессом: [counts] — статус → число устройств, [total] — адресатов. */
data class GroupCommandView(val group: GroupCommand, val total: Int, val counts: Map<CommandStatus, Int>)

/** Порт `group_commands`. Только в транзакции. */
interface GroupCommandRepository {
    suspend fun insert(group: GroupCommand)

    suspend fun find(id: String): GroupCommand?
}
