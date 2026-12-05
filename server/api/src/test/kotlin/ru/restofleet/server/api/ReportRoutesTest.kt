package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.slot
import org.junit.Test
import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.availability.Availability
import ru.restofleet.server.domain.availability.AvailabilityBucket
import ru.restofleet.server.domain.availability.AvailabilityQuery
import ru.restofleet.server.domain.availability.BucketPlan
import ru.restofleet.server.domain.availability.BucketSize
import ru.restofleet.server.domain.availability.RestaurantAvailability
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.incident.Incident
import ru.restofleet.server.domain.incident.IncidentEvidence
import ru.restofleet.server.domain.incident.IncidentKind
import ru.restofleet.server.domain.incident.IncidentThresholds
import ru.restofleet.server.domain.report.BackendRow
import ru.restofleet.server.domain.report.ProblemDeviceRow
import ru.restofleet.server.domain.report.Report
import ru.restofleet.server.domain.report.ReportQuery
import ru.restofleet.server.domain.report.RestaurantAvailabilityRow
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.rest.console.AvailabilityDto
import ru.restofleet.shared.protocol.rest.console.BackendAvailabilityRowDto
import ru.restofleet.shared.protocol.rest.console.ProblemDeviceRowDto
import ru.restofleet.shared.protocol.rest.console.ReportDto
import ru.restofleet.shared.protocol.rest.console.RestaurantAvailabilityRowDto

/** `GET /availability` и `GET /reports/{kind}` (ДМ5, план 5.4): параметры, область, JSON и CSV-вложение, ошибки. */
class ReportRoutesTest {
    private val kit = ApiTestKit()
    private val restaurant = Samples.restaurant.copy(name = "=Кафе")
    private val window = Window(FROM, TO)

    @Test
    fun `availability passes the query and the observer scope and maps buckets and incidents`() = kit.run {
        val query = slot<AvailabilityQuery>()
        val scope = slot<RestaurantScope>()
        kit.observerRestaurants[kit.observer.id] = setOf(restaurant.id)
        val incident = Incident(
            "i-1", IncidentKind.BACKEND_LOCAL, "api", listOf(restaurant.id), FROM + 1,
            IncidentEvidence(FROM, emptyList(), 0, IncidentThresholds(50, 3, 12)), resolvedAt = FROM + 2,
        )
        val buckets = listOf(AvailabilityBucket(FROM, 0.5, 120, 4), AvailabilityBucket(FROM + 300_000, null, null, 0))
        coEvery { kit.reports.availability(capture(query), capture(scope)) } returns Outcome.Success(
            Availability(
                "api", BucketPlan(BucketSize.FIVE_MINUTES, FROM, FROM + 600_000),
                listOf(RestaurantAvailability(restaurant, buckets, listOf(incident))),
            ),
        )

        val url = "/api/v1/availability?target=api&from=$FROM&to=2027-01-15T09:00:00Z&bucket=300" +
            "&restaurant=${restaurant.id.value}"
        val response = client.get(url) { bearer(kit.token(kit.observer)) }
        val dto = RfJson.decodeFromString(AvailabilityDto.serializer(), response.bodyAsText())

        assertThat(response.status).isEqualTo(HttpStatusCode.OK)
        assertThat(query.captured).isEqualTo(AvailabilityQuery("api", FROM, TO, 300, restaurant.id))
        assertThat(scope.captured).isEqualTo(RestaurantScope.Only(setOf(restaurant.id)))
        assertThat(dto.bucketSec).isEqualTo(300)
        assertThat(dto.from to dto.to).isEqualTo(FROM to FROM + 600_000)
        val row = dto.restaurants.single()
        assertThat(row.restaurant.code).isEqualTo("MSK-01")
        assertThat(row.buckets.map { Triple(it.upRatio, it.p95Ms, it.samples) })
            .containsExactly(Triple(0.5, 120L, 4), Triple(null, null, 0)).inOrder()
        assertThat(row.incidents.single().let { Triple(it.kind, it.from, it.to) })
            .isEqualTo(Triple("backend_local", FROM + 1, FROM + 2))
    }

    @Test
    fun `availability rejects a missing target, a non-integer bucket and maps domain errors`() = kit.run {
        coEvery { kit.reports.availability(AvailabilityQuery("kds"), any()) } returns
            Outcome.Failure(ServerError.NotFound("restaurant", "r-x"))
        coEvery { kit.reports.availability(AvailabilityQuery("api", bucketSec = 60), any()) } returns
            Outcome.Failure(ServerError.Validation("bucket", "unsupported"))

        val missing = client.get("/api/v1/availability") { bearer(kit.token()) }
        val notInt = client.get("/api/v1/availability?target=api&bucket=5m") { bearer(kit.token()) }
        val unsupported = client.get("/api/v1/availability?target=api&bucket=60") { bearer(kit.token()) }
        val notFound = client.get("/api/v1/availability?target=kds") { bearer(kit.token()) }

        assertThat(missing.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(missing.bodyAsText()).contains("target")
        assertThat(notInt.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(unsupported.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(notFound.status).isEqualTo(HttpStatusCode.NotFound)
    }

    @Test
    fun `reports answer json by default`() = kit.run {
        val query = ReportQuery(FROM, TO, restaurant.id)
        coEvery { kit.reports.restaurants(query, RestaurantScope.All) } returns
            Outcome.Success(Report(window, listOf(RestaurantAvailabilityRow(restaurant, 3, 0.75, null))))
        coEvery { kit.reports.problemDevices(ReportQuery(), RestaurantScope.All) } returns
            Outcome.Success(Report(window, listOf(ProblemDeviceRow(DEVICE, "Кухня", restaurant, 2, 15))))
        coEvery { kit.reports.backend(ReportQuery(), RestaurantScope.All) } returns Outcome.Success(
            Report(window, listOf(BackendRow(restaurant, 0.99, 400, mapOf(IncidentKind.BACKEND_GLOBAL to 1)))),
        )

        val restaurants = client.get(
            "/api/v1/reports/restaurants?from=$FROM&to=$TO&restaurant=${restaurant.id.value}",
        ) { bearer(kit.token()) }
        val devices = client.get("/api/v1/reports/problem-devices?format=json") { bearer(kit.token(kit.support)) }
        val backend = client.get("/api/v1/reports/backend") { bearer(kit.token()) }

        assertThat(restaurants.status).isEqualTo(HttpStatusCode.OK)
        val restaurantsDto = RfJson.decodeFromString(
            ReportDto.serializer(RestaurantAvailabilityRowDto.serializer()), restaurants.bodyAsText(),
        )
        assertThat(restaurantsDto.from to restaurantsDto.to).isEqualTo(FROM to TO)
        assertThat(restaurantsDto.rows.single().let { Triple(it.devices, it.deviceOnlineRatio, it.backendUpRatio) })
            .isEqualTo(Triple(3, 0.75, null))
        val deviceRow = RfJson.decodeFromString(
            ReportDto.serializer(ProblemDeviceRowDto.serializer()), devices.bodyAsText(),
        ).rows.single()
        assertThat(deviceRow).isEqualTo(ProblemDeviceRowDto(DEVICE.value, "Кухня", deviceRow.restaurant, 2, 15))
        val backendRow = RfJson.decodeFromString(
            ReportDto.serializer(BackendAvailabilityRowDto.serializer()), backend.bodyAsText(),
        ).rows.single()
        assertThat(backendRow.incidents).containsExactly("backend_global", 1)
        assertThat(backendRow.p95Ms).isEqualTo(400)
    }

    @Test
    fun `csv report is an attachment with BOM, semicolons and formula protection`() = kit.run {
        coEvery { kit.reports.restaurants(ReportQuery(FROM, TO), RestaurantScope.All) } returns
            Outcome.Success(Report(window, listOf(RestaurantAvailabilityRow(restaurant, 3, 0.75, null))))

        val response = client.get("/api/v1/reports/restaurants?from=$FROM&to=$TO&format=csv") {
            bearer(kit.token())
        }
        val body = response.bodyAsText()

        assertThat(response.status).isEqualTo(HttpStatusCode.OK)
        assertThat(response.headers[HttpHeaders.ContentType]).isEqualTo("text/csv; charset=UTF-8")
        assertThat(response.headers[HttpHeaders.ContentDisposition])
            .isEqualTo("attachment; filename=\"restaurants-20270115T0800Z-20270115T0900Z.csv\"")
        assertThat(body).startsWith("\uFEFFКод ресторана;")
        assertThat(body).contains("\r\nMSK-01;'=Кафе;2027-01-15T11:00:00+03:00;")
    }

    @Test
    fun `unknown format is a validation error and the use case is not called`() = kit.run {
        val response = client.get("/api/v1/reports/backend?format=xlsx") { bearer(kit.token()) }

        assertThat(response.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(response.bodyAsText()).contains("format")
        coVerify(exactly = 0) { kit.reports.backend(any(), any()) }
    }

    private companion object {
        const val FROM = 1_800_000_000_000L
        const val TO = 1_800_003_600_000L
        val DEVICE: DeviceId = DeviceId.parse("d-report-1")!!
    }
}
