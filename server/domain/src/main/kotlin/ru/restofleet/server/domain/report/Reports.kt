package ru.restofleet.server.domain.report

import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.incident.IncidentKind
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.DeviceId

/** Запрос отчёта (FR-BE-55): окно по умолчанию — последние [DEFAULT_SPAN_MS], [restaurant] — один ресторан. */
data class ReportQuery(val from: Long? = null, val to: Long? = null, val restaurant: RestaurantId? = null) {
    companion object {
        const val DEFAULT_SPAN_MS: Long = 7 * 86_400_000L
    }
}

/** Отчёт: окно и строки. */
data class Report<T>(val window: Window, val rows: List<T>)

/** «Доступность ресторанов»: доля времени online активных устройств и доля успешных проб `api`. */
data class RestaurantAvailabilityRow(
    val restaurant: Restaurant,
    val devices: Int,
    val deviceOnlineRatio: Double?,
    val backendUpRatio: Double?,
)

/** «Проблемные устройства»: тревоги, открытые в окне, и минуты offline. */
data class ProblemDeviceRow(
    val deviceId: DeviceId,
    val name: String?,
    val restaurant: Restaurant,
    val alerts: Int,
    val offlineMin: Long,
)

/** «Бэкенд»: доля успешных проб `api`, p95 (по гистограмме `probe_1h`) и инциденты окна по видам. */
data class BackendRow(
    val restaurant: Restaurant,
    val upRatio: Double?,
    val p95Ms: Long?,
    val incidents: Map<IncidentKind, Int>,
)

/**
 * Время online активного устройства в окне ([onlineMs] — сумма пересечений `device_sessions` с окном, открытая
 * сессия — до конца окна или «сейчас»). Выведенные устройства в отчёты не входят.
 */
data class DeviceUptime(
    val deviceId: DeviceId,
    val name: String?,
    val restaurantId: RestaurantId,
    val createdAt: Long,
    val onlineMs: Long,
) {
    /** Время, когда устройство могло быть online: от регистрации (или начала окна) до конца окна или [now]. */
    fun exposureMs(window: Window, now: Long): Long =
        (minOf(window.to, now) - maxOf(window.from, createdAt)).coerceAtLeast(0)

    fun offlineMs(window: Window, now: Long): Long = (exposureMs(window, now) - onlineMs).coerceAtLeast(0)
}

/** Данные отчётов. Только в транзакции. */
interface ReportRepository {
    /** Активные устройства, зарегистрированные до конца окна, и их время online в окне. */
    suspend fun deviceUptime(window: Window, now: Long): List<DeviceUptime>

    /** Число тревог устройств, открытых в окне. */
    suspend fun alertCounts(window: Window): Map<DeviceId, Int>
}

/** Цель проверки «бэкенд» в отчётах (FR-BE-55). */
const val BACKEND_TARGET = "api"
