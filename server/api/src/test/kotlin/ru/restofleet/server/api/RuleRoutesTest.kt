package ru.restofleet.server.api

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.mockk.coEvery
import io.mockk.slot
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.rule.AlertRuleOverride
import ru.restofleet.server.domain.rule.AlertRuleWrite
import ru.restofleet.server.domain.rule.RuleScope
import ru.restofleet.shared.kernel.Outcome

/** Редактор правил в API (реш. 619, 656) и фильтр устройств по версии приложения (FR-CN-04). */
class RuleRoutesTest {
    private val kit = ApiTestKit()

    @Test
    fun `catalog lists twelve rules, writes map the global ref and only admin writes`() = kit.run {
        val write = slot<AlertRuleWrite>()
        coEvery { kit.rules.save(null, capture(write), any()) } answers {
            Outcome.Success(
                AlertRuleOverride("o-1", RuleId.R04, RuleScope.GLOBAL, "-", true, emptyMap(), 60, true, 1, 2, "admin"),
            )
        }
        coEvery { kit.rules.delete("o-1", any()) } returns Outcome.Success(Unit)

        val specs =
            client.get("/api/v1/alert-rules/specs") { bearer(kit.token(kit.support)) }.json()["items"]!!.jsonArray
        val created = client.post("/api/v1/alert-rules") {
            bearer(kit.token())
            json("""{"ruleId":"R-04","scope":"global","durationSec":60,"workHoursOnly":true}""")
        }
        val bySupport = client.post("/api/v1/alert-rules") {
            bearer(kit.token(kit.support))
            json("""{"ruleId":"R-04","scope":"global"}""")
        }
        val unknown =
            client.post("/api/v1/alert-rules") { bearer(kit.token()); json("""{"ruleId":"R-99","scope":"global"}""") }
        val deleted = client.delete("/api/v1/alert-rules/o-1") { bearer(kit.token()) }

        assertThat(specs).hasSize(12)
        assertThat(specs.first().jsonObject["ruleId"]!!.jsonPrimitive.content).isEqualTo("R-01")
        assertThat(created.status).isEqualTo(HttpStatusCode.Created)
        assertThat(write.captured.ref).isEqualTo("-")
        assertThat(created.json().containsKey("ref")).isFalse()
        assertThat(bySupport.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(unknown.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(deleted.status).isEqualTo(HttpStatusCode.NoContent)
    }

    @Test
    fun `devices can be filtered by app version`() = kit.run {
        val filter = slot<DeviceFilter>()
        coEvery { kit.devices.list(capture(filter), any()) } returns emptyList()

        client.get("/api/v1/devices?app=com.android.chrome&appVersionLt=600") { bearer(kit.token()) }
        val bad = client.get("/api/v1/devices?app=x&appVersionLt=abc") { bearer(kit.token()) }

        assertThat(filter.captured.app).isEqualTo("com.android.chrome")
        assertThat(filter.captured.appVersionLt).isEqualTo(600)
        assertThat(bad.status).isEqualTo(HttpStatusCode.BadRequest)
    }
}
