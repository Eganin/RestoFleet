package ru.restofleet.console.feature.reports.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

class ReportsDomainTest {
    private val sokol = RestaurantRef("r1", "MSK-01", "Сокол")

    private class Repo : ReportsRepository {
        val queries = mutableListOf<Pair<String, ReportQuery>>()
        var auditCalls = mutableListOf<List<Any?>>()
        var auditResult: Outcome<List<AuditRecord>, ConsoleError> = Outcome.Success(emptyList())
        var failing = false
        override suspend fun restaurants(): Outcome<List<RestaurantRef>, ConsoleError> = Outcome.Success(listOf(RestaurantRef("r1", "MSK-01", "Сокол")))
        override suspend fun availability(query: ReportQuery): Outcome<ReportData<AvailabilityRow>, ConsoleError> {
            queries += "availability" to query
            return if (failing) Outcome.Failure(ConsoleError.Network) else Outcome.Success(ReportData(query.from, query.to, emptyList()))
        }
        override suspend fun problemDevices(query: ReportQuery): Outcome<ReportData<ProblemDeviceRow>, ConsoleError> {
            queries += "problem" to query
            return Outcome.Success(ReportData(query.from, query.to, emptyList()))
        }
        override suspend fun backend(query: ReportQuery): Outcome<ReportData<BackendRow>, ConsoleError> {
            queries += "backend" to query
            return Outcome.Success(ReportData(query.from, query.to, emptyList()))
        }
        override suspend fun csv(tab: ReportTab, query: ReportQuery): Outcome<CsvFile, ConsoleError> {
            queries += "csv:${tab.name}" to query
            return Outcome.Success(CsvFile("a.csv", byteArrayOf(1)))
        }
        override suspend fun audit(filter: AuditFilter, from: Long, to: Long, offset: Int, limit: Int): Outcome<List<AuditRecord>, ConsoleError> {
            auditCalls += listOf(filter, from, to, offset, limit)
            return auditResult
        }
    }

    private fun record(id: String = "a", type: String = "device", objectId: String? = "d1") =
        AuditRecord(id, 1L, "ivanova", "support", "shadow.update", type, objectId, "Изменение", emptyMap())

    private val clock = Clock { 1_000_000_000L }

    @Test
    fun `every report tab asks for the window that ends now`() = runTest {
        val repo = Repo()
        val load = LoadReport(repo, clock)

        assertThat(load(ReportTab.Restaurants, ReportPeriod.Week, "r1")).isInstanceOf(Outcome.Success::class.java)
        load(ReportTab.ProblemDevices, ReportPeriod.Day, null)
        val backend = (load(ReportTab.Backend, ReportPeriod.Month, null) as Outcome.Success).value

        assertThat(repo.queries.map { it.first }).containsExactly("availability", "problem", "backend").inOrder()
        assertThat(repo.queries[0].second).isEqualTo(ReportQuery(1_000_000_000L - 7 * 86_400_000L, 1_000_000_000L, "r1"))
        assertThat(repo.queries[1].second.from).isEqualTo(1_000_000_000L - 86_400_000L)
        assertThat(backend).isInstanceOf(TabData.Backend::class.java)
        assertThat(load(ReportTab.Audit, ReportPeriod.Day, null)).isEqualTo(Outcome.Failure(ConsoleError.InvalidInput("tab", "not_a_report")))
        repo.failing = true
        assertThat(load(ReportTab.Restaurants, ReportPeriod.Day, null)).isEqualTo(Outcome.Failure(ConsoleError.Network))
    }

    @Test
    fun `csv is exported for report tabs only`() = runTest {
        val repo = Repo()
        val export = ExportReportCsv(repo, clock)

        assertThat((export(ReportTab.Backend, ReportPeriod.Day, "r1") as Outcome.Success).value.name).isEqualTo("a.csv")
        assertThat(repo.queries.single().first).isEqualTo("csv:Backend")
        assertThat(export(ReportTab.Audit, ReportPeriod.Day, null)).isEqualTo(Outcome.Failure(ConsoleError.InvalidInput("tab", "not_a_report")))
    }

    @Test
    fun `audit page - trims the user, asks the window, reports more pages when full`() = runTest {
        val repo = Repo()
        val load = LoadAudit(repo, clock)
        repo.auditResult = Outcome.Success(List(LoadAudit.PAGE_SIZE) { record("a$it") })

        val full = (load(AuditFilter(user = "  ivanova ", action = "shadow.update"), 50) as Outcome.Success).value

        assertThat(full.hasMore).isTrue()
        assertThat(full.offset).isEqualTo(50)
        val call = repo.auditCalls.single()
        assertThat((call[0] as AuditFilter).user).isEqualTo("ivanova")
        assertThat(call[1]).isEqualTo(1_000_000_000L - 7 * 86_400_000L)
        assertThat(call[3]).isEqualTo(50)
        assertThat(call[4]).isEqualTo(LoadAudit.PAGE_SIZE)

        repo.auditResult = Outcome.Success(listOf(record()))
        assertThat((load(AuditFilter(), 0) as Outcome.Success).value.hasMore).isFalse()
        repo.auditResult = Outcome.Failure(ConsoleError.Forbidden)
        assertThat(load(AuditFilter(), 0)).isEqualTo(Outcome.Failure(ConsoleError.Forbidden))
    }

    @Test
    fun `audit record to object link - table`() {
        assertThat(AuditLinks.of(record(type = "device", objectId = "d1"))).isEqualTo(AuditLink.Device("d1"))
        assertThat(AuditLinks.of(record(type = "restaurant", objectId = "r1"))).isEqualTo(AuditLink.Restaurant("r1"))
        assertThat(AuditLinks.of(record(type = "incident", objectId = "i1"))).isEqualTo(AuditLink.Incident("i1"))
        assertThat(AuditLinks.of(record(type = "command", objectId = "c1"))).isNull()
        assertThat(AuditLinks.of(record(type = "rule", objectId = "x"))).isNull()
        assertThat(AuditLinks.of(record(type = "device", objectId = null))).isNull()
        assertThat(AuditLinks.of(record(type = "device", objectId = " "))).isNull()
    }

    @Test
    fun `csv file names`() {
        assertThat(CsvNames.of(ReportTab.Restaurants, "2026-12-01", "2026-12-05")).isEqualTo("restofleet-restaurants-2026-12-01-2026-12-05.csv")
        assertThat(CsvNames.of(ReportTab.ProblemDevices, "a", "b")).isEqualTo("restofleet-problem-devices-a-b.csv")
        assertThat(CsvNames.of(ReportTab.Backend, "a", "b")).isEqualTo("restofleet-backend-a-b.csv")
        assertThat(CsvNames.of(ReportTab.Audit, "a", "b")).isEqualTo("restofleet-audit-a-b.csv")
    }

    @Test
    fun `tabs, periods and restaurants`() = runTest {
        assertThat(ReportTab.entries.map { it.title }).containsExactly("Доступность ресторанов", "Проблемные устройства", "Бэкенд", "Аудит").inOrder()
        assertThat(ReportPeriod.entries.map { it.spanMs }).containsExactly(86_400_000L, 7 * 86_400_000L, 30 * 86_400_000L).inOrder()
        assertThat((LoadReportRestaurants(Repo())() as Outcome.Success).value).containsExactly(sokol)
    }
}
