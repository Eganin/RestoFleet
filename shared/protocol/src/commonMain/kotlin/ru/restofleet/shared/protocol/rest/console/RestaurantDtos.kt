package ru.restofleet.shared.protocol.rest.console

import kotlinx.serialization.Serializable
import ru.restofleet.shared.protocol.dto.WorkHoursDto

/**
 * Ресторан (FR-BE-01); в Android-консоли — только просмотр (FR-CN-03), создание и правка — Desktop (FR-CN-15).
 * [workHours] не задан — ресторан открыт всегда (реш. 631). [devicesTotal] и [devicesOnline] — активные устройства
 * ресторана (Д, заявка B, реш. 655): в списке и карточке, без второго запроса.
 */
@Serializable
data class RestaurantDto(
    val id: String,
    val code: String,
    val name: String,
    val city: String,
    val address: String,
    val timezone: String,
    val createdAt: Long,
    val updatedAt: Long,
    val workHours: WorkHoursDto? = null,
    val devicesTotal: Int? = null,
    val devicesOnline: Int? = null,
)

/** `POST /restaurants`; набор проверок — фикстура `restaurant-validation-cases.json` (реш. 620, 636). */
@Serializable
data class CreateRestaurantRequestDto(
    val code: String,
    val name: String,
    val city: String,
    val address: String = "",
    val timezone: String,
    val workHours: WorkHoursDto? = null,
)

/**
 * `PATCH /restaurants/{id}`: отсутствующее поле не меняется; код неизменяем (реш. 620) — поля `code` нет.
 * [clearWorkHours] = `true` — сбросить рабочие часы (ресторан открыт всегда, реш. 655); вместе с [workHours] — 400.
 */
@Serializable
data class UpdateRestaurantRequestDto(
    val name: String? = null,
    val city: String? = null,
    val address: String? = null,
    val timezone: String? = null,
    val workHours: WorkHoursDto? = null,
    val clearWorkHours: Boolean? = null,
)

/** Ссылка на ресторан внутри тревог, инцидентов и сводки: достаточно для строки списка без второго запроса. */
@Serializable
data class RestaurantRefDto(
    val id: String,
    val code: String,
    val name: String,
)
