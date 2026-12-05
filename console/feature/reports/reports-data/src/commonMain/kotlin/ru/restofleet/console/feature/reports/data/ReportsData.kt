package ru.restofleet.console.feature.reports.data

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.LocalTime
import ru.restofleet.console.core.common.TimeZones
import ru.restofleet.console.core.network.apiCall
import ru.restofleet.console.feature.reports.domain.AuditFilter
import ru.restofleet.console.feature.reports.domain.AuditRecord
import ru.restofleet.console.feature.reports.domain.AvailabilityRow
import ru.restofleet.console.feature.reports.domain.BackendRow
import ru.restofleet.console.feature.reports.domain.CsvFile
import ru.restofleet.console.feature.reports.domain.CsvNames
import ru.restofleet.console.feature.reports.domain.ProblemDeviceRow
import ru.restofleet.console.feature.reports.domain.ReportData
import ru.restofleet.console.feature.reports.domain.ReportQuery
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.console.feature.reports.domain.ReportsRepository
import ru.restofleet.console.feature.reports.domain.RestaurantRef
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.map
import ru.restofleet.shared.protocol.rest.console.AuditRecordDto
import ru.restofleet.shared.protocol.rest.console.BackendAvailabilityRowDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.ProblemDeviceRowDto
import ru.restofleet.shared.protocol.rest.console.ReportDto
import ru.restofleet.shared.protocol.rest.console.ReportFormats
import ru.restofleet.shared.protocol.rest.console.ReportKinds
import ru.restofleet.shared.protocol.rest.console.RestaurantAvailabilityRowDto
import ru.restofleet.shared.protocol.rest.console.RestaurantDto
import ru.restofleet.shared.protocol.rest.console.RestaurantRefDto

class ReportsApi(private val client: HttpClient) {
    suspend fun restaurants(): Outcome<ItemsDto<RestaurantDto>, ConsoleError> = apiCall { client.get(ConsolePaths.RESTAURANTS) }

    suspend fun availability(q: ReportQuery): Outcome<ReportDto<RestaurantAvailabilityRowDto>, ConsoleError> =
        apiCall { client.get(ConsolePaths.report(ReportKinds.RESTAURANTS)) { report(q, ReportFormats.JSON) } }

    suspend fun problemDevices(q: ReportQuery): Outcome<ReportDto<ProblemDeviceRowDto>, ConsoleError> =
        apiCall { client.get(ConsolePaths.report(ReportKinds.PROBLEM_DEVICES)) { report(q, ReportFormats.JSON) } }

    suspend fun backend(q: ReportQuery): Outcome<ReportDto<BackendAvailabilityRowDto>, ConsoleError> =
        apiCall { client.get(ConsolePaths.report(ReportKinds.BACKEND)) { report(q, ReportFormats.JSON) } }

    suspend fun csv(kind: String, q: ReportQuery): Outcome<ByteArray, ConsoleError> =
        apiCall { client.get(ConsolePaths.report(kind)) { report(q, ReportFormats.CSV) } }

    suspend fun audit(filter: AuditFilter, from: Long, to: Long, offset: Int, limit: Int): Outcome<ItemsDto<AuditRecordDto>, ConsoleError> =
        apiCall {
            client.get(ConsolePaths.AUDIT) {
                parameter("from", from)
                parameter("to", to)
                filter.user.takeIf { it.isNotEmpty() }?.let { parameter("user", it) }
                filter.action?.let { parameter("action", it) }
                filter.objectType?.let { parameter("objectType", it) }
                parameter("limit", limit)
                parameter("offset", offset)
            }
        }

    private fun HttpRequestBuilder.report(q: ReportQuery, format: String) {
        parameter("from", q.from)
        parameter("to", q.to)
        q.restaurantId?.let { parameter("restaurant", it) }
        parameter("format", format)
    }
}

class ReportsRepositoryImpl(
    private val api: ReportsApi,
    private val offset: (Long) -> Int = TimeZones::offsetMinutes,
) : ReportsRepository {
    override suspend fun restaurants(): Outcome<List<RestaurantRef>, ConsoleError> =
        api.restaurants().map { dto -> dto.items.map { RestaurantRef(it.id, it.code, it.name) }.sortedBy { it.name } }

    override suspend fun availability(query: ReportQuery) = api.availability(query).map { dto ->
        ReportData(
            dto.from, dto.to,
            dto.rows.map { AvailabilityRow(it.restaurant.toDomain(), it.devices, it.deviceOnlineRatio, it.backendUpRatio) },
        )
    }

    override suspend fun problemDevices(query: ReportQuery) = api.problemDevices(query).map { dto ->
        ReportData(
            dto.from, dto.to,
            dto.rows.map { ProblemDeviceRow(it.deviceId, it.name, it.restaurant.toDomain(), it.alerts, it.offlineMin) },
        )
    }

    override suspend fun backend(query: ReportQuery) = api.backend(query).map { dto ->
        ReportData(dto.from, dto.to, dto.rows.map { BackendRow(it.restaurant.toDomain(), it.upRatio, it.p95Ms, it.incidents) })
    }

    override suspend fun csv(tab: ReportTab, query: ReportQuery): Outcome<CsvFile, ConsoleError> {
        val kind = when (tab) {
            ReportTab.Restaurants -> ReportKinds.RESTAURANTS
            ReportTab.ProblemDevices -> ReportKinds.PROBLEM_DEVICES
            ReportTab.Backend -> ReportKinds.BACKEND
            ReportTab.Audit -> return Outcome.Failure(ConsoleError.InvalidInput("tab", "not_a_report"))
        }
        val name = CsvNames.of(tab, LocalTime.isoDate(query.from, offset(query.from)), LocalTime.isoDate(query.to, offset(query.to)))
        return api.csv(kind, query).map { CsvFile(name, it) }
    }

    override suspend fun audit(filter: AuditFilter, from: Long, to: Long, offset: Int, limit: Int) =
        api.audit(filter, from, to, offset, limit).map { dto -> dto.items.map { it.toDomain() } }
}

private fun RestaurantRefDto.toDomain() = RestaurantRef(id, code, name)

private fun AuditRecordDto.toDomain() =
    AuditRecord(id, ts, login, role, action, objectType, objectId, summary, flatten(details))

/** `{"name":{"from":"a","to":"b"}}` → `name.from = a`, `name.to = b`: плоский вид для строки аудита. */
internal fun flatten(json: JsonObject): Map<String, String> {
    val out = linkedMapOf<String, String>()
    fun walk(prefix: String, element: JsonElement) {
        when (element) {
            is JsonObject -> element.forEach { (k, v) -> walk(if (prefix.isEmpty()) k else "$prefix.$k", v) }
            is JsonArray -> out[prefix] = element.joinToString(", ") { (it as? JsonPrimitive)?.content ?: it.toString() }
            is JsonPrimitive -> out[prefix] = element.content
        }
    }
    json.forEach { (k, v) -> walk(k, v) }
    return out
}
