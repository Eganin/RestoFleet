package ru.restofleet.console.feature.profiles.data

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
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileScope
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue

class ProfilesRepositoryTest {
    private val log: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val restaurant = ProfileRef(ProfileScope.Restaurant, "6f1d2c3b-4a5e-4f60-8a71-92b3c4d5e601")

    private fun repo(status: HttpStatusCode = HttpStatusCode.OK, onPath: (String) -> String? = { null }) = ProfilesRepositoryImpl(
        ProfilesApi(
            MockHttp.client { req ->
                log += req.method.value + " " + req.url.encodedPath
                bodies += String(req.body.toByteArray())
                val path = req.url.encodedPath
                when {
                    status != HttpStatusCode.OK -> respond("", status)
                    onPath(path) != null -> json(onPath(path)!!)
                    path.endsWith("/applied") -> json(Fixtures.text("rest-console-applied-report"))
                    path.endsWith("/restaurants") -> json("""{"items":[${Fixtures.text("rest-console-restaurant")}]}""")
                    path.endsWith("/param-profiles") ->
                        json("""{"items":[${Fixtures.text("rest-console-param-profile")},{"scope":"global","document":{},"version":1,"updatedAt":1,"updatedBy":"a"},{"scope":"device","ref":"d1","document":{},"version":1,"updatedAt":1,"updatedBy":"a"},{"scope":"future","document":{},"version":1,"updatedAt":1,"updatedBy":"a"}]}""")
                    else -> json(Fixtures.text("rest-console-param-profile"))
                }
            },
        ),
    )

    @Test
    fun `tree lists restaurants and the layers that exist, ignoring device and unknown scopes`() = runTest {
        val tree = (repo().tree() as Outcome.Success).value

        assertThat(tree.restaurants.single().code).isEqualTo("MSK-01")
        assertThat(tree.existing).containsExactly(ProfileRef.GLOBAL, restaurant)
        assertThat(log).containsExactly("GET /api/v1/param-profiles", "GET /api/v1/restaurants")
    }

    @Test
    fun `layer maps the document, nulls become removals`() = runTest {
        val layer = (repo().layer(restaurant) as Outcome.Success).value

        assertThat(log.single()).isEqualTo("GET /api/v1/param-profiles/restaurant/${restaurant.ref}")
        assertThat(layer.version).isEqualTo(4)
        assertThat(layer.updatedBy).isEqualTo("support")
        assertThat(layer.layer.document["telemetry"]).isEqualTo(ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(60.0))))
        assertThat(layer.layer.removed).containsExactly(listOf("thresholds", "fgAbsentMin"))
    }

    @Test
    fun `the global layer is addressed with a dash`() = runTest {
        repo().layer(ProfileRef.GLOBAL)
        assertThat(log.single()).isEqualTo("GET /api/v1/param-profiles/global/-")
    }

    @Test
    fun `a missing layer is an empty layer of version zero, other errors stay errors`() = runTest {
        val empty = (repo(HttpStatusCode.NotFound).layer(ProfileRef(ProfileScope.Role, "kitchen")) as Outcome.Success).value
        assertThat(empty.version).isEqualTo(0)
        assertThat(empty.layer).isEqualTo(ShadowLayer.EMPTY)
        assertThat(repo(HttpStatusCode.Forbidden).layer(restaurant)).isEqualTo(Outcome.Failure(ConsoleError.Forbidden))
    }

    @Test
    fun `save puts the layer with null removals and the expected version`() = runTest {
        val layer = ShadowLayer(
            ShadowDocument(mapOf("telemetry" to ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(30.0))))),
            setOf(listOf("watchedApps")),
        )

        val saved = (repo().save(restaurant, layer, 4) as Outcome.Success).value

        assertThat(log.single()).isEqualTo("PUT /api/v1/param-profiles/restaurant/${restaurant.ref}")
        assertThat(bodies.single()).contains("\"expectedVersion\":4")
        assertThat(bodies.single()).contains("\"watchedApps\":null")
        assertThat(bodies.single()).contains("\"intervalSec\":30")
        assertThat(saved.version).isEqualTo(4)
    }

    @Test
    fun `conflict and validation errors are mapped`() = runTest {
        assertThat(repo(HttpStatusCode.Conflict).save(restaurant, ShadowLayer.EMPTY, 1)).isEqualTo(Outcome.Failure(ConsoleError.Conflict(null)))
        assertThat(repo(HttpStatusCode.UnprocessableEntity).save(restaurant, ShadowLayer.EMPTY, 1)).isInstanceOf(Outcome.Failure::class.java)
    }

    @Test
    fun `applied report is mapped with reasons`() = runTest {
        val report = (repo().applied(restaurant) as Outcome.Success).value

        assertThat(log.single()).isEqualTo("GET /api/v1/param-profiles/restaurant/${restaurant.ref}/applied")
        assertThat(report.applied).isEqualTo(7)
        assertThat(report.total).isEqualTo(9)
        assertThat(report.pending.map { it.reason }).containsExactly("offline", "errors").inOrder()
        assertThat(report.pending.first().name).isEqualTo("Кухня 1")
        assertThat(report.pending.last().name).isNull()
        assertThat(report.errors).containsExactly("kiosk:requires_device_owner")
    }

    @Test
    fun `codec round trips layers and values and rejects non-JSON`() {
        val codec = JsonProfileCodec()
        val layer = (codec.parseLayer("""{"telemetry":{"intervalSec":60},"watchedApps":null}""") as Outcome.Success).value

        assertThat(layer.removed).containsExactly(listOf("watchedApps"))
        assertThat(codec.renderLayer(layer)).contains("\"watchedApps\":null")
        assertThat(codec.parseLayer("[1]")).isInstanceOf(Outcome.Failure::class.java)
        assertThat(codec.parseLayer("{")).isInstanceOf(Outcome.Failure::class.java)
        assertThat(codec.parseValue("[{\"id\":\"a\"}]")).isInstanceOf(ShadowValue.List::class.java)
        assertThat(codec.parseValue("nope")).isNull()
        assertThat(codec.renderValue(ShadowValue.List(listOf(ShadowValue.Str("a"))))).isEqualTo("[\"a\"]")
    }
}
