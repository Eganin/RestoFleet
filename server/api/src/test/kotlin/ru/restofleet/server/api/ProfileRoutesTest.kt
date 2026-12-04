package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.put
import io.ktor.http.HttpStatusCode
import io.mockk.coEvery
import io.mockk.slot
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import ru.restofleet.server.domain.device.DeviceCounts
import ru.restofleet.server.domain.profile.ParamProfile
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantPatch
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowLayer

/** Профили в API (реш. 618, 653) и заявки B к ресторанам (счётчики устройств, сброс часов; реш. 655). */
class ProfileRoutesTest {
    private val kit = ApiTestKit()

    @Test
    fun `put passes the layer with nulls and the version, global needs admin`() = kit.run {
        val key = ProfileKey(ProfileScope.RESTAURANT, "r-1")
        val layer = slot<ShadowLayer>()
        coEvery { kit.profiles.update(key, capture(layer), 3, any()) } answers {
            Outcome.Success(ParamProfile(key, layer.captured, 4, 9, "support"))
        }
        val support = kit.token(kit.support)

        val saved = client.put("/api/v1/param-profiles/restaurant/r-1") {
            bearer(support)
            json(
                """{"document":{"thresholds":{"fgAbsentMin":null},"telemetry":{"intervalSec":60}},""" +
                    """"expectedVersion":3}""",
            )
        }
        val global = client.put("/api/v1/param-profiles/global/-") {
            bearer(support)
            json("""{"document":{},"expectedVersion":0}""")
        }
        val unknown = client.get("/api/v1/param-profiles/planet/x") { bearer(support) }

        assertThat(saved.status).isEqualTo(HttpStatusCode.OK)
        assertThat(layer.captured.removed).containsExactly(listOf("thresholds", "fgAbsentMin"))
        val document = saved.json()["document"]!!.jsonObject
        assertThat(document["thresholds"]!!.jsonObject["fgAbsentMin"]).isEqualTo(JsonNull)
        assertThat(saved.json()["version"]!!.jsonPrimitive.content).isEqualTo("4")
        assertThat(global.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(unknown.status).isEqualTo(HttpStatusCode.BadRequest)
    }

    @Test
    fun `restaurants carry device counts and work hours can be cleared`() = kit.run {
        coEvery { kit.restaurants.list() } returns listOf(Samples.restaurant)
        coEvery { kit.restaurants.counts() } returns DeviceCounts(
            5, 3, 2, 0, mapOf(Samples.restaurant.id to 5), mapOf(Samples.restaurant.id to 3),
        )
        val patch = slot<RestaurantPatch>()
        coEvery { kit.restaurants.update(RestaurantId(Samples.RESTAURANT_ID), capture(patch), any()) } returns
            Outcome.Success(Samples.restaurant)

        val item = client.get("/api/v1/restaurants") { bearer(kit.token()) }.json()["items"]!!.jsonArray.single()
            .jsonObject
        val cleared = client.patch("/api/v1/restaurants/${Samples.RESTAURANT_ID}") {
            bearer(kit.token())
            json("""{"clearWorkHours":true}""")
        }
        val both = client.patch("/api/v1/restaurants/${Samples.RESTAURANT_ID}") {
            bearer(kit.token())
            json("""{"clearWorkHours":true,"workHours":{"days":{}}}""")
        }

        assertThat(item["devicesTotal"]!!.jsonPrimitive.content).isEqualTo("5")
        assertThat(item["devicesOnline"]!!.jsonPrimitive.content).isEqualTo("3")
        assertThat(cleared.status).isEqualTo(HttpStatusCode.OK)
        assertThat(patch.captured.clearWorkHours).isTrue()
        assertThat(both.status).isEqualTo(HttpStatusCode.BadRequest)
    }
}
