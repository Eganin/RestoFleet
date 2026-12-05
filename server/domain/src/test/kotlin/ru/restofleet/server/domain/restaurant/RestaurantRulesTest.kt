package ru.restofleet.server.domain.restaurant

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule
import java.io.File

/**
 * Валидация ресторана по общей фикстуре `restaurant-validation-cases.json` (реш. 620, 636): тот же набор случаев
 * проверяет консоль (ДМ7). Каждый случай — `base` + `patch` → первая ошибка (`field`, `reason`) или успех.
 */
class RestaurantRulesTest {
    private val fixture = Json.parseToJsonElement(
        File(System.getProperty("fixturesDir"), "restaurant-validation-cases.json").readText(),
    ).jsonObject

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content

    private fun draftOf(json: JsonObject) = RestaurantDraft(
        code = json.text("code").orEmpty(),
        name = json.text("name").orEmpty(),
        city = json.text("city").orEmpty(),
        address = json.text("address").orEmpty(),
        timezone = json.text("timezone").orEmpty(),
        workHours = json["workHours"]?.jsonObject?.get("days")?.jsonObject?.let { days ->
            WorkSchedule(
                days.mapValues { (_, intervals) ->
                    intervals.jsonArray.map {
                        WorkInterval(it.jsonObject.text("from").orEmpty(), it.jsonObject.text("to").orEmpty())
                    }
                },
            )
        },
    )

    @Test
    fun everyCaseOfTheSharedFixture() {
        val base = fixture.getValue("base").jsonObject
        val cases = fixture.getValue("cases").jsonArray.map { it.jsonObject }
        assertThat(cases.size).isAtLeast(MIN_CASES)
        cases.forEach { case ->
            val name = case.text("name")
            val draft = draftOf(JsonObject(base + case.getValue("patch").jsonObject))
            val actual = RestaurantRules.validate(RestaurantRules.normalize(draft))
            val expected = case.text("field")?.let { ServerError.Validation(it, case.text("reason").orEmpty()) }
            assertWithMessage(name).that(actual).isEqualTo(expected)
        }
    }

    private companion object {
        const val MIN_CASES = 30
    }
}
