package ru.restofleet.shared.protocol.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import ru.restofleet.shared.kernel.DeviceId

/**
 * Групповая команда ресторана в `rf/v1/rest/{id}/broadcast` (FR-BE-42, реш. 614): одна публикация на ресторан,
 * [roles] — роли устройств-адресатов (пусто — всем). Устройство исполняет её как обычную `cmd/req` с
 * `cmdId = <groupId>:<deviceId>` ([toRequest]) и отвечает на свой `cmd/res`.
 */
@Serializable
data class BroadcastCommandDto(
    val groupId: String,
    val type: String,
    val params: JsonObject = JsonObject(emptyMap()),
    val expiresAt: Long? = null,
    val roles: List<String> = emptyList(),
) {
    fun appliesTo(role: String): Boolean = roles.isEmpty() || role in roles

    fun toRequest(deviceId: DeviceId): CommandRequestDto = CommandRequestDto(
        cmdId = GroupCommandIds.cmdId(groupId, deviceId),
        type = type,
        params = params,
        expiresAt = expiresAt,
        groupId = groupId,
    )
}

/** `cmdId` участника группы: `<groupId>:<deviceId>`; `deviceId` не содержит `:` (`DeviceId`). */
object GroupCommandIds {
    private const val SEPARATOR = ':'

    fun cmdId(groupId: String, deviceId: DeviceId): String = "$groupId$SEPARATOR${deviceId.value}"

    /** id группы из `cmdId` участника; обычная команда — `null`. */
    fun groupIdOf(cmdId: String): String? =
        cmdId.substringBeforeLast(SEPARATOR, missingDelimiterValue = "").takeIf { it.isNotEmpty() }
}
