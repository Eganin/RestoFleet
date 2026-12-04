package ru.restofleet.console.feature.reports.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.testing.Fixtures
import ru.restofleet.console.core.testing.MockHttp
import ru.restofleet.console.core.testing.MockHttp.json
import ru.restofleet.console.feature.reports.domain.AuditFilter
import ru.restofleet.console.feature.reports.domain.ReportPeriod
import ru.restofleet.console.feature.reports.domain.ReportQuery
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson

class ReportsRepositoryTest {
    private val log: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val query = ReportQuery(1_796_468_400_000L, 1_796_554_800_000L, "r1")

    private fun repo(status: HttpStatusCode = HttpStatusCode.OK) = ReportsRepositoryImpl(
        ReportsApi(
            MockHttp.client { req ->
                log += req.method.value + " " + req.url.encodedPath + "?" + req.url.encodedQuery
                val path = req.url.encodedPath
                when {
                    status != HttpStatusCode.OK -> respond("", status)
                    req.url.parameters["format"] == "csv" ->
                        respond("﻿a;b\r\n".toByteArray(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Text.CSV.toString()))
                    path.endsWith("/restaurants") && path.contains("reports") -> json(Fixtures.text("rest-console-report-restaurants"))
                    path.endsWith("/restaurants") -> json("""{"items":[${Fixtures.text("rest-console-restaurant")}]}""")
                    path.endsWith("/problem-devices") -> json(Fixtures.text("rest-console-report-problem-devices"))
                    path.endsWith("/backend") -> json(Fixtures.text("rest-console-report-backend"))
                    else -> json(Fixtures.text("rest-console-audit-page"))
                }
            },
        ),
        offset = { 180 },
    )

    @Test
    fun `restaurants become refs sorted by name`() = runTest {
        val refs = (repo().restaurants() as Outcome.Success).value
        assertThat(refs.single().code).isEqualTo("MSK-01")
        assertThat(log.single()).isEqualTo("GET /api/v1/restaurants?")
    }

    @Test
    fun `reports ask the window, the restaurant and json`() = runTest {
        val repo = repo()

        val availability = (repo.availability(query) as Outcome.Success).value
        val problems = (repo.problemDevices(query) as Outcome.Success).value
        val backend = (repo.backend(query) as Outcome.Success).value

        assertThat(log[0]).isEqualTo("GET /api/v1/reports/restaurants?from=1796468400000&to=1796554800000&restaurant=r1&format=json")
        assertThat(log[1]).contains("/api/v1/reports/problem-devices?")
        assertThat(log[2]).contains("/api/v1/reports/backend?")
        assertThat(availability.rows.single().deviceOnlineRatio).isEqualTo(0.995)
        assertThat(availability.rows.single().restaurant.name).isEqualTo("Северная кухня")
        assertThat(problems.rows).isNotEmpty()
        assertThat(backend.rows.single().p95Ms).isEqualTo(820)
        assertThat(backend.rows.single().incidents).containsExactly("degradation", 1, "backend_local", 0)
        assertThat(repo.availability(query.copy(restaurantId = null)).let { log.last() }).doesNotContain("restaurant=")
    }

    @Test
    fun `csv is the server body with a file name from the local dates`() = runTest {
        val file = (repo().csv(ReportTab.Backend, query) as Outcome.Success).value

        assertThat(file.name).isEqualTo("restofleet-backend-2026-12-05-2026-12-06.csv")
        assertThat(String(file.bytes)).isEqualTo("﻿a;b\r\n")
        assertThat(log.single()).contains("format=csv")
        assertThat(repo().csv(ReportTab.Audit, query)).isEqualTo(Outcome.Failure(ConsoleError.InvalidInput("tab", "not_a_report")))
    }

    @Test
    fun `audit sends only the filters that are set and flattens the details`() = runTest {
        val repo = repo()

        val records = (repo.audit(AuditFilter(user = "admin", action = "restaurant.update", objectType = "restaurant", period = ReportPeriod.Day), 10, 20, 50, 50) as Outcome.Success).value

        assertThat(log.single()).isEqualTo("GET /api/v1/audit?from=10&to=20&user=admin&action=restaurant.update&objectType=restaurant&limit=50&offset=50")
        assertThat(records.single().action).isEqualTo("auth.login_failed")
        repo.audit(AuditFilter(), 1, 2, 0, 50)
        assertThat(log.last()).isEqualTo("GET /api/v1/audit?from=1&to=2&limit=50&offset=0")
    }

    @Test
    fun `details are flattened`() {
        val details = RfJson.parseToJsonElement("""{"name":{"from":"a","to":"b"},"count":2,"apps":["x","y"],"flag":true}""") as JsonObject

        assertThat(flatten(details)).containsExactly("name.from", "a", "name.to", "b", "count", "2", "apps", "x, y", "flag", "true").inOrder()
        assertThat(flatten(JsonObject(emptyMap()))).isEmpty()
    }

    @Test
    fun `failures are mapped`() = runTest {
        assertThat(repo(HttpStatusCode.Forbidden).availability(query)).isEqualTo(Outcome.Failure(ConsoleError.Forbidden))
        assertThat(repo(HttpStatusCode.Forbidden).audit(AuditFilter(), 1, 2, 0, 50)).isEqualTo(Outcome.Failure(ConsoleError.Forbidden))
        assertThat(repo(HttpStatusCode.InternalServerError).csv(ReportTab.Restaurants, query)).isEqualTo(Outcome.Failure(ConsoleError.Server(500, null)))
    }
}
