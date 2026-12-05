package ru.restofleet.console.feature.restaurants.data

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.testing.Fixtures
import ru.restofleet.console.core.testing.MockHttp
import ru.restofleet.console.core.testing.MockHttp.json
import ru.restofleet.console.feature.restaurants.domain.Restaurant
import ru.restofleet.console.feature.restaurants.domain.RestaurantDraft
import ru.restofleet.console.feature.restaurants.domain.RestaurantPatch
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

class RestaurantsRepositoryTest {
    private val fixture = Fixtures.text("rest-console-restaurant")
    private val second = fixture.replace("Северная кухня", "Арбат").replace("MSK-01", "MSK-09")
        .replace(Regex(""""id"\s*:\s*"[^"]+""""), """"id":"second-restaurant"""")
    private val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val bodies = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun repo(): RestaurantsRepositoryImpl =
        RestaurantsRepositoryImpl(
            RestaurantsApi(
                MockHttp.client { req ->
                    requests += req.method.value + " " + req.url.encodedPath + (req.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: "")
                    bodies += String(req.body.toByteArray())
                    val path = req.url.encodedPath
                    when {
                        req.method.value == "POST" || req.method.value == "PATCH" || path.count { it == '/' } > 3 -> json(fixture)
                        else -> json("""{"items":[$fixture,$second]}""")
                    }
                },
            ),
        )

    private fun restaurantId() = Regex(""""id"\s*:\s*"([^"]+)"""").find(fixture)!!.groupValues[1]

    @Test
    fun `maps restaurants, sorts them by name and takes device counters from the server`() = runTest {
        val counted = fixture.replace(Regex(""""name"\s*:"""), """"devicesTotal":3,"devicesOnline":2,"name":""")
        val repo = RestaurantsRepositoryImpl(RestaurantsApi(MockHttp.client { json("""{"items":[$counted,$second]}""") }))

        val list = (repo.list() as Outcome.Success).value

        assertThat(list.map { it.name }).containsExactly("Арбат", "Северная кухня").inOrder()
        val north = list.last()
        assertThat(north.city).isEqualTo("Москва")
        assertThat(north.code).isEqualTo("MSK-01")
        assertThat(north.devicesOnline).isEqualTo(2)
        assertThat(north.devicesTotal).isEqualTo(3)
        assertThat(list.first().devicesTotal).isNull()
    }

    @Test
    fun `failures are mapped`() = runTest {
        val repo = RestaurantsRepositoryImpl(RestaurantsApi(MockHttp.client { respond("", HttpStatusCode.Unauthorized) }))
        assertThat(repo.list()).isEqualTo(Outcome.Failure(ConsoleError.Unauthorized))
        assertThat(repo.get("x")).isEqualTo(Outcome.Failure(ConsoleError.Unauthorized))
    }

    @Test
    fun `get reads one restaurant`() = runTest {
        val restaurant = (repo().get(restaurantId()) as Outcome.Success).value

        assertThat(restaurant.code).isEqualTo("MSK-01")
        assertThat(requests.single()).startsWith("GET /api/v1/restaurants/")
    }

    @Test
    fun `create posts the draft with work hours and announces the change`() = runTest {
        val repo = repo()
        val hours = WorkSchedule(mapOf("fri" to listOf(WorkInterval("22:00", "02:00"))))

        repo.changes.test {
            val result = repo.create(RestaurantDraft("MSK-01", "Сокол", "Москва", "ул. А", "Europe/Moscow", hours))
            assertThat(result).isInstanceOf(Outcome.Success::class.java)
            awaitItem()
        }

        assertThat(requests.single()).isEqualTo("POST /api/v1/restaurants")
        assertThat(bodies.single()).contains("\"code\":\"MSK-01\"")
        assertThat(bodies.single()).contains("\"fri\"")
    }

    @Test
    fun `update patches only given fields, never sends the code and announces the change`() = runTest {
        val repo = repo()

        repo.changes.test {
            repo.update("r1", RestaurantPatch(name = "Новое"))
            awaitItem()
        }

        assertThat(requests.single()).isEqualTo("PATCH /api/v1/restaurants/r1")
        assertThat(bodies.single()).contains("\"name\":\"Новое\"")
        assertThat(bodies.single()).doesNotContain("code")
        assertThat(bodies.single()).doesNotContain("clearWorkHours")
    }

    @Test
    fun `clearing work hours sends the flag and no hours`() = runTest {
        val repo = repo()

        repo.update("r1", RestaurantPatch(clearWorkHours = true))

        assertThat(bodies.single()).contains("\"clearWorkHours\":true")
        assertThat(bodies.single()).doesNotContain("\"workHours\"")
    }

    @Test
    fun `a rejected save does not announce a change`() = runTest {
        val repo = RestaurantsRepositoryImpl(
            RestaurantsApi(MockHttp.client { respond("""{"code":"conflict","message":"x"}""", HttpStatusCode.Conflict) }),
        )
        repo.changes.test {
            val result = repo.create(RestaurantDraft("A", "B", "C", "", "UTC", null))
            assertThat(result).isInstanceOf(Outcome.Failure::class.java)
            expectNoEvents()
        }
    }

    @Test
    fun `restaurant model keeps nulls for unknown counters`() {
        val dto = Fixtures.text("rest-console-restaurant")
        assertThat(dto).isNotEmpty()
        assertThat(Restaurant("1", "c", "n", "ci", "a").devicesTotal).isNull()
    }
}
