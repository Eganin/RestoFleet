package ru.restofleet.agent.domain.model

import ru.restofleet.shared.shadow.WorkSchedule

/**
 * Желаемая конфигурация агента из `shadow/desired`. [version] растёт на бэкенде; агент применяет только новее
 * [ru.restofleet.agent.domain.port.ShadowStore.appliedVersion]. [thresholds] агент проверяет сам на каждом тике
 * телеметрии (`EvaluateThresholds`, FR-AG-40/41, реш. 202) и возвращает в `shadow/reported` как эхо.
 *
 * Поля Д (AG-52, реш. 618, 625), все необязательные: [workHours] и [timezone] — рабочие часы ресторана (вне часов
 * `fg_absent` не созревает); [kiosk] — желаемый киоск (Device Owner); [allowedApps] — allowlist lock task, `null` —
 * не управляется.
 */
data class DesiredShadow(
    val version: Long,
    val telemetryIntervalSec: Int,
    val watchedApps: List<String>,
    val probes: List<ProbeTarget>,
    val thresholds: Thresholds = Thresholds(),
    val workHours: WorkSchedule? = null,
    val timezone: String? = null,
    val kiosk: KioskSpec? = null,
    val allowedApps: List<String>? = null,
)

/** Желаемый киоск: [enabled] — держать [pkg] в lock task; [url] — страница браузера-киоска (адрес кухонной станции). */
data class KioskSpec(val enabled: Boolean, val pkg: String, val url: String? = null)

/**
 * Пороги из `shadow/desired`; значения по умолчанию — из примера ТЗ 7.2 (действуют и до первой тени). Порог теплового
 * статуса в тени не задаётся: это константа агента `SEVERE` (реш. 218).
 */
data class Thresholds(
    val batteryLowPct: Int = 20,
    val tempHighC: Double = 45.0,
    val fgAbsentMin: Int = 10,
)
