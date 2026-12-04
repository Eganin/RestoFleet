package ru.restofleet.console.feature.availability.data

import com.google.common.truth.Truth.assertThat
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.testing.Fixtures
import ru.restofleet.console.core.testing.MockHttp
import ru.restofleet.console.core.testing.MockHttp.json
import ru.restofleet.console.feature.availability.domain.AvailabilityTarget
import ru.restofleet.shared.kernel.Outcome

class AvailabilityRepositoryTest {
    private var query = ""

    private fun repo(status: HttpStatusCode = HttpStatusCode.OK, body: String = Fixtures.text("rest-console-availability")) =
        AvailabilityRepositoryImpl(
            AvailabilityApi(
                MockHttp.client { req ->
                    query = req.url.encodedPath + "?" + req.url.encodedQuery
                    if (status == HttpStatusCode.OK) json(body) else respond("", status)
                },
            ),
        )

    @Test
    fun `request carries target, window, bucket and restaurant`() = runTest {
        repo().load(AvailabilityTarget.Kds, 10, 20, 3_600, "r1")

        assertThat(query).isEqualTo("/api/v1/availability?target=kds&from=10&to=20&bucket=3600&restaurant=r1")
        repo().load(AvailabilityTarget.Api, 1, 2, 60, null)
        assertThat(query).doesNotContain("restaurant")
    }

    @Test
    fun `fixture is mapped, buckets without ratio mean no data`() = runTest {
        val map = (repo().load(AvailabilityTarget.Api, 0, 1, 3_600, null) as Outcome.Success).value

        assertThat(map.target).isEqualTo(AvailabilityTarget.Api)
        assertThat(map.bucketSec).isEqualTo(3_600)
        val row = map.rows.single()
        assertThat(row.name).isEqualTo("Северная кухня")
        assertThat(row.buckets.map { it.upRatio }).containsExactly(0.98, null).inOrder()
        assertThat(row.buckets.first().p95Ms).isEqualTo(640)
        assertThat(row.incidents.single().to).isNull()
        assertThat(row.incidents.single().kind).isEqualTo("degradation")
    }

    @Test
    fun `rows are sorted by name, unknown target falls back to the requested one`() = runTest {
        val body = """{"target":"future","from":1,"to":2,"bucketSec":60,"restaurants":[
            {"restaurant":{"id":"2","code":"B","name":"Яр"},"buckets":[{"ts":5,"samples":1},{"ts":1,"samples":1}]},
            {"restaurant":{"id":"1","code":"A","name":"Арбат"}}]}"""

        val map = (repo(body = body).load(AvailabilityTarget.Ref, 1, 2, 60, null) as Outcome.Success).value

        assertThat(map.target).isEqualTo(AvailabilityTarget.Ref)
        assertThat(map.rows.map { it.name }).containsExactly("Арбат", "Яр").inOrder()
        assertThat(map.rows.last().buckets.map { it.ts }).containsExactly(1L, 5L).inOrder()
    }

    @Test
    fun `failures are mapped`() = runTest {
        assertThat(repo(HttpStatusCode.Forbidden).load(AvailabilityTarget.Api, 0, 1, 60, null)).isEqualTo(Outcome.Failure(ConsoleError.Forbidden))
        assertThat(repo(HttpStatusCode.NotFound).load(AvailabilityTarget.Api, 0, 1, 60, null)).isEqualTo(Outcome.Failure(ConsoleError.NotFound))
    }
}
