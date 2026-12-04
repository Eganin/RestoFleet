package ru.restofleet.shared.protocol.rest.console

import kotlinx.serialization.Serializable

/**
 * `GET /availability?target=&from=&to=&bucket=&restaurant=` (FR-BE-38, CN-11): рестораны × корзины времени по цели
 * [target] (`api`, `kds`, `ref`, `gateway`). [bucketSec] — 300 (≤ 24 ч), 3 600 (≤ 30 сут), 86 400 (больше).
 */
@Serializable
data class AvailabilityDto(
    val target: String,
    val from: Long,
    val to: Long,
    val bucketSec: Int,
    val restaurants: List<RestaurantAvailabilityDto> = emptyList(),
)

@Serializable
data class RestaurantAvailabilityDto(
    val restaurant: RestaurantRefDto,
    val buckets: List<AvailabilityBucketDto> = emptyList(),
    val incidents: List<AvailabilityIncidentDto> = emptyList(),
)

/** Корзина: [ts] — начало; нет данных — [upRatio] и [p95Ms] `null` (не 0), [samples] = 0. */
@Serializable
data class AvailabilityBucketDto(
    val ts: Long,
    val upRatio: Double? = null,
    val p95Ms: Long? = null,
    val samples: Int,
)

/** Инцидент на шкале: [kind] — `IncidentKinds`, [to] = `null` — открыт. */
@Serializable
data class AvailabilityIncidentDto(
    val id: String,
    val kind: String,
    val from: Long,
    val to: Long? = null,
)

/**
 * Отчёт (`GET /reports/{kind}?from=&to=&restaurant=&format=json|csv`, FR-BE-55): CSV — RFC 4180, `;`, UTF-8 с BOM,
 * защита от формул (реш. 622).
 */
@Serializable
data class ReportDto<T>(
    val from: Long,
    val to: Long,
    val rows: List<T> = emptyList(),
)

object ReportKinds {
    const val RESTAURANTS = "restaurants"
    const val PROBLEM_DEVICES = "problem-devices"
    const val BACKEND = "backend"
    val ALL: List<String> = listOf(RESTAURANTS, PROBLEM_DEVICES, BACKEND)
}

object ReportFormats {
    const val JSON = "json"
    const val CSV = "csv"
}

/** «Доступность ресторанов»: доля времени online устройств (по сессиям) и доступность бэкенда (`api`). */
@Serializable
data class RestaurantAvailabilityRowDto(
    val restaurant: RestaurantRefDto,
    val devices: Int,
    val deviceOnlineRatio: Double? = null,
    val backendUpRatio: Double? = null,
)

/** «Проблемные устройства»: топ по числу тревог и минутам offline. */
@Serializable
data class ProblemDeviceRowDto(
    val deviceId: String,
    val name: String? = null,
    val restaurant: RestaurantRefDto,
    val alerts: Int,
    val offlineMin: Long,
)

/** «Бэкенд»: доступность `api`, p95 и число инцидентов по видам (`IncidentKinds` → n). */
@Serializable
data class BackendAvailabilityRowDto(
    val restaurant: RestaurantRefDto,
    val upRatio: Double? = null,
    val p95Ms: Long? = null,
    val incidents: Map<String, Int> = emptyMap(),
)
