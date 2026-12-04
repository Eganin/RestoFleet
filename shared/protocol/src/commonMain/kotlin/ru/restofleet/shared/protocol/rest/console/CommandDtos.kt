package ru.restofleet.shared.protocol.rest.console

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** `POST /devices/{id}/commands`: типы — `CommandTypes` протокола (`ping`, `reboot`, …), TTL 1…86 400 с. */
@Serializable
data class SendCommandRequestDto(
    val type: String,
    val params: JsonObject = JsonObject(emptyMap()),
    val ttlSec: Int = DEFAULT_TTL_SEC,
) {
    companion object {
        /** Совпадает с умолчанием домена бэкенда (`CommandRequest.DEFAULT_TTL_SEC`, проверяет тест `server:api`). */
        const val DEFAULT_TTL_SEC = 300
    }
}

/**
 * Команда и её статус (FR-BE-41): `queued → delivered → succeeded | failed | unsupported | expired`; `result` — объект
 * со строковыми значениями из `cmd/res` (реш. 221), `reason` — причина отказа (`expired`, `broker_unavailable`, …).
 * История устройства — `GET /devices/{id}/commands`, новые сначала.
 */
@Serializable
data class CommandDto(
    val cmdId: String,
    val deviceId: String,
    val type: String,
    val params: JsonObject,
    val status: String,
    val createdAt: Long,
    val expiresAt: Long,
    val deliveredAt: Long? = null,
    val finishedAt: Long? = null,
    val result: Map<String, String>? = null,
    val reason: String? = null,
    /** Команда — часть групповой (`GET /group-commands/{groupId}`, реш. 614). */
    val groupId: String? = null,
)

/**
 * Ответ `428` на опасную команду без заголовка `X-RF-Confirm` (FR-BE-43, реш. 613): повторить тот же запрос с
 * `X-RF-Confirm: <confirmToken>` до [expiresAt] (TTL 120 с, одноразовый, привязан к пользователю, цели и
 * `type + params`). [summary] — что подтверждается, для диалога. [toString] токен не раскрывает.
 */
@Serializable
data class CommandConfirmationDto(
    val confirmToken: String,
    val expiresAt: Long,
    val summary: String,
) {
    override fun toString(): String = "CommandConfirmationDto(confirmToken=***, expiresAt=$expiresAt, summary=$summary)"
}

/**
 * `POST /restaurants/{id}/commands` (FR-BE-42, реш. 614): команда всем активным устройствам ресторана с ролью из
 * [roles] (`null` или пусто — всем). Опасные — как у одиночной: admin и `X-RF-Confirm`.
 */
@Serializable
data class GroupCommandRequestDto(
    val type: String,
    val params: JsonObject = JsonObject(emptyMap()),
    val roles: List<String>? = null,
    val ttlSec: Int = SendCommandRequestDto.DEFAULT_TTL_SEC,
)

/** Групповая команда и прогресс: [counts] — статус ([CommandStatuses]) → число устройств, [total] — адресатов. */
@Serializable
data class GroupCommandDto(
    val id: String,
    val restaurantId: String,
    val type: String,
    val roles: List<String> = emptyList(),
    val createdAt: Long,
    val createdBy: String,
    val total: Int,
    val counts: Map<String, Int> = emptyMap(),
)

/** Статусы команды на бэкенде (FR-BE-41): итоговые — все, кроме `queued` и `delivered`. */
object CommandStatuses {
    const val QUEUED = "queued"
    const val DELIVERED = "delivered"
    const val SUCCEEDED = "succeeded"
    const val FAILED = "failed"
    const val UNSUPPORTED = "unsupported"
    const val EXPIRED = "expired"
    val FINAL: Set<String> = setOf(SUCCEEDED, FAILED, UNSUPPORTED, EXPIRED)
}
