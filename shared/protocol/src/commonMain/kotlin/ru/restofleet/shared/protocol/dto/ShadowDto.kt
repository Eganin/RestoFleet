package ru.restofleet.shared.protocol.dto

import kotlinx.serialization.Serializable

/**
 * `rf/v1/dev/{id}/shadow/desired`, retained, QoS 1. Поля Д (AG-52, реш. 618) необязательны — тень П остаётся
 * валидной: [workHours] и [timezone] — из карточки ресторана; [kiosk] — желаемый киоск (Device Owner);
 * [allowedApps] — allowlist lock task (`null` — не управляется). Серверные ключи профиля (`minAppVersions`) в `desired`
 * не публикуются.
 */
@Serializable
data class ShadowDesiredDto(
    val version: Long,
    val telemetry: TelemetryConfigDto,
    val thresholds: ThresholdsDto,
    val watchedApps: List<String> = emptyList(),
    val probes: List<ProbeTargetDto> = emptyList(),
    val workHours: WorkHoursDto? = null,
    val timezone: String? = null,
    val kiosk: KioskDto? = null,
    val allowedApps: List<String>? = null,
)

/** `rf/v1/dev/{id}/shadow/reported`: та же структура, что desired, плюс отметка применения (ТЗ 7.2). */
@Serializable
data class ShadowReportedDto(
    val version: Long,
    val telemetry: TelemetryConfigDto,
    val thresholds: ThresholdsDto,
    val watchedApps: List<String> = emptyList(),
    val probes: List<ProbeTargetDto> = emptyList(),
    val workHours: WorkHoursDto? = null,
    val timezone: String? = null,
    val kiosk: KioskDto? = null,
    val allowedApps: List<String>? = null,
    val appliedVersion: Long,
    val appliedAt: Long,
    val errors: List<String> = emptyList(),
)

@Serializable
data class TelemetryConfigDto(val intervalSec: Int)

/**
 * Желаемый киоск (AG-52, реш. 625): `enabled` — агент держит [pkg] в lock task (вне Device Owner —
 * `requires_device_owner` в `reported.errors`), [url] — страница для браузера-киоска.
 */
@Serializable
data class KioskDto(
    val enabled: Boolean,
    val pkg: String,
    val url: String? = null,
)

@Serializable
data class ThresholdsDto(
    val batteryLowPct: Int,
    val tempHighC: Double,
    val fgAbsentMin: Int,
)

@Serializable
data class ProbeTargetDto(
    val id: String,
    /** `http` | `tcp` | `gateway` (`ProbeTypes`; у `gateway` `url` пустой — адрес шлюза определяет агент, AG-36) */
    val type: String,
    val url: String,
    val intervalSec: Int,
    val timeoutMs: Long,
    val failThreshold: Int,
    val reference: Boolean = false,
    /**
     * Ожидаемый HTTP-статус (FR-AG-30, реш. 219): `null` — успех любой код ниже 400; иначе успех только при точном
     * совпадении. Агент возвращает поле в `reported` как есть, иначе `delta` тени не опустеет.
     */
    val expectedStatus: Int? = null,
)
