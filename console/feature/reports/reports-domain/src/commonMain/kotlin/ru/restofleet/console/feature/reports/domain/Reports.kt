package ru.restofleet.console.feature.reports.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/** Вкладки отчётов (FR-CN-14); аудит — вкладка со своими фильтрами. */
enum class ReportTab(val title: String) {
    Restaurants("Доступность ресторанов"),
    ProblemDevices("Проблемные устройства"),
    Backend("Бэкенд"),
    Audit("Аудит"),
}

enum class ReportPeriod(val title: String, val spanMs: Long) {
    Day("24 ч", DAY_MS),
    Week("7 сут", WEEK_MS),
    Month("30 сут", MONTH_MS),
}

private const val DAY_MS = 86_400_000L
private const val WEEK_MS = 7 * DAY_MS
private const val MONTH_MS = 30 * DAY_MS

data class RestaurantRef(val id: String, val code: String, val name: String)

data class AvailabilityRow(val restaurant: RestaurantRef, val devices: Int, val deviceOnlineRatio: Double?, val backendUpRatio: Double?)

data class ProblemDeviceRow(val deviceId: String, val name: String?, val restaurant: RestaurantRef, val alerts: Int, val offlineMin: Long)

data class BackendRow(val restaurant: RestaurantRef, val upRatio: Double?, val p95Ms: Long?, val incidents: Map<String, Int>)

data class ReportData<T>(val from: Long, val to: Long, val rows: List<T>)

/** Параметры отчёта: окно времени и необязательный ресторан. */
data class ReportQuery(val from: Long, val to: Long, val restaurantId: String?)

/** Файл CSV для сохранения: UTF-8 с BOM, `;` (реш. 622) — как отдаёт сервер. */
class CsvFile(val name: String, val bytes: ByteArray)

/** Запись аудита (FR-CN-14): [details] — плоское представление `details` сервера. */
data class AuditRecord(
    val id: String,
    val ts: Long,
    val login: String,
    val role: String,
    val action: String,
    val objectType: String,
    val objectId: String?,
    val summary: String,
    val details: Map<String, String>,
)

data class AuditFilter(
    val user: String = "",
    val action: String? = null,
    val objectType: String? = null,
    val period: ReportPeriod = ReportPeriod.Week,
)

interface ReportsRepository {
    suspend fun restaurants(): Outcome<List<RestaurantRef>, ConsoleError>

    suspend fun availability(query: ReportQuery): Outcome<ReportData<AvailabilityRow>, ConsoleError>

    suspend fun problemDevices(query: ReportQuery): Outcome<ReportData<ProblemDeviceRow>, ConsoleError>

    suspend fun backend(query: ReportQuery): Outcome<ReportData<BackendRow>, ConsoleError>

    /** Тот же отчёт в CSV (`format=csv`); [tab] — не аудит. */
    suspend fun csv(tab: ReportTab, query: ReportQuery): Outcome<CsvFile, ConsoleError>

    suspend fun audit(filter: AuditFilter, from: Long, to: Long, offset: Int, limit: Int): Outcome<List<AuditRecord>, ConsoleError>
}

class LoadReportRestaurants(private val repository: ReportsRepository) {
    suspend operator fun invoke(): Outcome<List<RestaurantRef>, ConsoleError> = repository.restaurants()
}

/** Данные вкладки за период, заканчивающийся сейчас. */
sealed interface TabData {
    data class Restaurants(val data: ReportData<AvailabilityRow>) : TabData

    data class ProblemDevices(val data: ReportData<ProblemDeviceRow>) : TabData

    data class Backend(val data: ReportData<BackendRow>) : TabData
}

class LoadReport(private val repository: ReportsRepository, private val clock: Clock) {
    suspend operator fun invoke(tab: ReportTab, period: ReportPeriod, restaurantId: String?): Outcome<TabData, ConsoleError> {
        val now = clock.nowMillis()
        val query = ReportQuery(now - period.spanMs, now, restaurantId)
        return when (tab) {
            ReportTab.Restaurants -> repository.availability(query).map { TabData.Restaurants(it) }
            ReportTab.ProblemDevices -> repository.problemDevices(query).map { TabData.ProblemDevices(it) }
            ReportTab.Backend -> repository.backend(query).map { TabData.Backend(it) }
            ReportTab.Audit -> Outcome.Failure(ConsoleError.InvalidInput("tab", "not_a_report"))
        }
    }

    private fun <A, B> Outcome<A, ConsoleError>.map(f: (A) -> B): Outcome<B, ConsoleError> = when (this) {
        is Outcome.Success -> Outcome.Success(f(value))
        is Outcome.Failure -> this
    }
}

class ExportReportCsv(private val repository: ReportsRepository, private val clock: Clock) {
    suspend operator fun invoke(tab: ReportTab, period: ReportPeriod, restaurantId: String?): Outcome<CsvFile, ConsoleError> {
        if (tab == ReportTab.Audit) return Outcome.Failure(ConsoleError.InvalidInput("tab", "not_a_report"))
        val now = clock.nowMillis()
        return repository.csv(tab, ReportQuery(now - period.spanMs, now, restaurantId))
    }
}

/** Страница аудита: [hasMore] — страница полная, дальше могут быть записи. */
data class AuditPage(val records: List<AuditRecord>, val offset: Int, val hasMore: Boolean)

class LoadAudit(private val repository: ReportsRepository, private val clock: Clock) {
    suspend operator fun invoke(filter: AuditFilter, offset: Int): Outcome<AuditPage, ConsoleError> {
        val now = clock.nowMillis()
        val trimmed = filter.copy(user = filter.user.trim())
        return when (val result = repository.audit(trimmed, now - filter.period.spanMs, now, offset, PAGE_SIZE)) {
            is Outcome.Success -> Outcome.Success(AuditPage(result.value, offset, result.value.size >= PAGE_SIZE))
            is Outcome.Failure -> result
        }
    }

    companion object {
        const val PAGE_SIZE = 50
    }
}

/** Куда ведёт запись аудита (переход «строка → объект»). */
sealed interface AuditLink {
    data class Device(val id: String) : AuditLink

    data class Restaurant(val id: String) : AuditLink

    data class Incident(val id: String) : AuditLink
}

object AuditLinks {
    /** `null` — у объекта нет экрана в консоли (команды, правила, пользователи …). */
    fun of(record: AuditRecord): AuditLink? {
        val id = record.objectId?.takeIf { it.isNotBlank() } ?: return null
        return when (record.objectType) {
            "device" -> AuditLink.Device(id)
            "restaurant" -> AuditLink.Restaurant(id)
            "incident" -> AuditLink.Incident(id)
            else -> null
        }
    }
}

/** Имя файла выгрузки: вид отчёта и даты окна (в местном поясе вызывающего). */
object CsvNames {
    fun of(tab: ReportTab, from: String, to: String): String {
        val kind = when (tab) {
            ReportTab.Restaurants -> "restaurants"
            ReportTab.ProblemDevices -> "problem-devices"
            ReportTab.Backend -> "backend"
            ReportTab.Audit -> "audit"
        }
        return "restofleet-$kind-$from-$to.csv"
    }
}
