package ru.restofleet.console.core.testing

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.restofleet.shared.protocol.RfJson

/**
 * Случай общей фикстуры `restaurant-validation-cases.json` (реш. 620, 636): `base` + `patch` уже слиты.
 * [workHours] — `null`, если часов в случае нет; иначе день → интервалы `(from, to)`.
 * [field] и [reason] — первая ошибка или `null`, если случай валиден.
 */
data class RestaurantCase(
    val name: String,
    val code: String,
    val title: String,
    val city: String,
    val address: String,
    val timezone: String,
    val workHours: Map<String, List<Pair<String, String>>>?,
    val field: String?,
    val reason: String?,
)

object RestaurantCases {
    fun load(): List<RestaurantCase> {
        val root = RfJson.parseToJsonElement(Fixtures.text("restaurant-validation-cases")).jsonObject
        val base = root.getValue("base").jsonObject
        return root.getValue("cases").jsonArray.map { it.jsonObject.toCase(base) }
    }

    private fun JsonObject.toCase(base: JsonObject): RestaurantCase {
        val merged = base + getValue("patch").jsonObject
        fun text(key: String) = merged[key]?.jsonPrimitive?.content.orEmpty()
        return RestaurantCase(
            name = getValue("name").jsonPrimitive.content,
            code = text("code"),
            title = text("name"),
            city = text("city"),
            address = text("address"),
            timezone = text("timezone"),
            workHours = merged["workHours"]?.jsonObject?.getValue("days")?.jsonObject?.mapValues { (_, intervals) ->
                (intervals as JsonArray).map { it.jsonObject.getValue("from").str() to it.jsonObject.getValue("to").str() }
            },
            field = this["field"]?.jsonPrimitive?.content,
            reason = this["reason"]?.jsonPrimitive?.content,
        )
    }

    private fun kotlinx.serialization.json.JsonElement.str(): String = (this as JsonPrimitive).content
}
