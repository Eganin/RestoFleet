package ru.restofleet.shared.protocol.rest.console

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Области профиля параметров (FR-BE-22, реш. 618, 653): слои сливаются в порядке [ALL] — глобальный, роль, ресторан,
 * устройство (ресторан главнее роли, как у правил).
 */
object ProfileScopes {
    const val GLOBAL = "global"
    const val RESTAURANT = "restaurant"
    const val ROLE = "role"
    const val DEVICE = "device"
    val ALL: List<String> = listOf(GLOBAL, ROLE, RESTAURANT, DEVICE)

    /** `ref` глобального профиля в пути: `/param-profiles/global/-` (реш. 635). */
    const val GLOBAL_REF = "-"
}

/**
 * Слой профиля (`GET /param-profiles`, `GET /param-profiles/{scope}/{ref}`): [ref] — id ресторана, роль устройства
 * (`kitchen` …) или id устройства, у `global` — `null`. [document] — частичный документ `desired`: явный `null`
 * удаляет ключ нижнего слоя (`ShadowJson.layerFromJson`). Серверный ключ `minAppVersions` (R-11) в `desired` не идёт.
 */
@Serializable
data class ParamProfileDto(
    val scope: String,
    val ref: String? = null,
    val document: JsonObject,
    val version: Long,
    val updatedAt: Long,
    val updatedBy: String,
)

/** `PUT /param-profiles/{scope}/{ref}`: [expectedVersion] — `0` для нового слоя; не совпала — `409`. */
@Serializable
data class ParamProfilePutDto(
    val document: JsonObject,
    val expectedVersion: Long,
)

/**
 * «Применено X из Y» (`GET /param-profiles/{scope}/{ref}/applied`, реш. 618): [applied] — активные устройства
 * области с `reported.appliedVersion = desired.version` и пустой `delta`, [total] — все активные устройства области;
 * [errors] — различные коды `reported.errors` устройств области.
 */
@Serializable
data class AppliedReportDto(
    val applied: Int,
    val total: Int,
    val pending: List<PendingDeviceDto> = emptyList(),
    val errors: List<String> = emptyList(),
)

/** Не применившее устройство: [reason] — [PendingReasons]. */
@Serializable
data class PendingDeviceDto(
    val deviceId: String,
    val name: String? = null,
    val reason: String,
)

object PendingReasons {
    const val OFFLINE = "offline"
    const val NOT_APPLIED = "not_applied"
    const val DELTA = "delta"
    const val ERRORS = "errors"
    val ALL: List<String> = listOf(OFFLINE, NOT_APPLIED, DELTA, ERRORS)
}

/** `GET /devices/{id}/desired/resolved`: итоговый `desired` и вклад слоёв снизу вверх (какие ключи корня задал). */
@Serializable
data class ResolvedDesiredDto(
    val document: JsonObject,
    val layers: List<ResolvedLayerDto> = emptyList(),
)

@Serializable
data class ResolvedLayerDto(
    val scope: String,
    val ref: String? = null,
    val keys: List<String> = emptyList(),
)
