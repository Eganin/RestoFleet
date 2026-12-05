package ru.restofleet.console.feature.rules.data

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
import ru.restofleet.console.feature.rules.domain.ParamKind
import ru.restofleet.console.feature.rules.domain.RuleScope
import ru.restofleet.console.feature.rules.domain.RuleWrite
import ru.restofleet.shared.kernel.Outcome

class RulesRepositoryTest {
    private val log: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    private fun repo(status: HttpStatusCode = HttpStatusCode.OK, restaurantsFail: Boolean = false) = RulesRepositoryImpl(
        RulesApi(
            MockHttp.client { req ->
                log += req.method.value + " " + req.url.encodedPath
                bodies += String(req.body.toByteArray())
                val path = req.url.encodedPath
                when {
                    status != HttpStatusCode.OK -> respond("", status)
                    path.endsWith("/specs") -> json("""{"items":[${Fixtures.text("rest-console-rule-spec")}]}""")
                    path.endsWith("/restaurants") ->
                        if (restaurantsFail) respond("", HttpStatusCode.InternalServerError) else json("""{"items":[${Fixtures.text("rest-console-restaurant")}]}""")
                    req.method.value == "GET" ->
                        json("""{"items":[${Fixtures.text("rest-console-alert-rule")},{"id":"x","ruleId":"R-02","scope":"galaxy","enabled":true,"version":1,"updatedAt":1,"updatedBy":"a"}]}""")
                    else -> json(Fixtures.text("rest-console-alert-rule"))
                }
            },
        ),
    )

    private val write = RuleWrite("R-04", RuleScope.Restaurant, "r1", true, mapOf("fgAbsentMin" to 15.0), 60, true, 2)

    @Test
    fun `catalog joins specs, overrides and restaurants, skipping unknown scopes`() = runTest {
        val catalog = (repo().catalog() as Outcome.Success).value

        val spec = catalog.specs.single()
        assertThat(spec.ruleId).isEqualTo("R-02")
        assertThat(spec.params.single().kind).isEqualTo(ParamKind.Int)
        assertThat(spec.params.single().min).isEqualTo(5.0)
        assertThat(spec.supportsDuration).isTrue()
        val rule = catalog.rules.single()
        assertThat(rule.scope).isEqualTo(RuleScope.Restaurant)
        assertThat(rule.params).containsExactly("fgAbsentMin", 15.0)
        assertThat(rule.workHoursOnly).isTrue()
        assertThat(catalog.restaurants.single().code).isEqualTo("MSK-01")
        assertThat(log).containsExactly("GET /api/v1/alert-rules/specs", "GET /api/v1/alert-rules", "GET /api/v1/restaurants")
    }

    @Test
    fun `restaurants are optional, other failures are errors`() = runTest {
        assertThat((repo(restaurantsFail = true).catalog() as Outcome.Success).value.restaurants).isEmpty()
        assertThat(repo(HttpStatusCode.Forbidden).catalog()).isEqualTo(Outcome.Failure(ConsoleError.Forbidden))
    }

    @Test
    fun `create posts the write, update puts it with the expected version, delete removes`() = runTest {
        val repo = repo()

        repo.create(write.copy(expectedVersion = null))
        repo.update("ar-01", write)
        assertThat(repo.delete("ar-01")).isEqualTo(Outcome.Success(Unit))

        assertThat(log).containsExactly("POST /api/v1/alert-rules", "PUT /api/v1/alert-rules/ar-01", "DELETE /api/v1/alert-rules/ar-01").inOrder()
        assertThat(bodies[0]).contains("\"scope\":\"restaurant\"")
        assertThat(bodies[0]).doesNotContain("expectedVersion\":2")
        assertThat(bodies[1]).contains("\"expectedVersion\":2")
        assertThat(bodies[1]).contains("\"workHoursOnly\":true")
    }

    @Test
    fun `conflicts and bad answers are mapped`() = runTest {
        assertThat(repo(HttpStatusCode.Conflict).update("a", write)).isEqualTo(Outcome.Failure(ConsoleError.Conflict(null)))
        assertThat(repo(HttpStatusCode.NotFound).delete("a")).isEqualTo(Outcome.Failure(ConsoleError.NotFound))
        val unknown = RulesRepositoryImpl(
            RulesApi(MockHttp.client { json("""{"id":"x","ruleId":"R-02","scope":"galaxy","enabled":true,"version":1,"updatedAt":1,"updatedBy":"a"}""") }),
        )
        assertThat(unknown.create(write)).isEqualTo(Outcome.Failure(ConsoleError.Server(0, "bad_response")))
    }
}
