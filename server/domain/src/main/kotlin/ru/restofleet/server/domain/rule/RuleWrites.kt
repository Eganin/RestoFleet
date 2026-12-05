package ru.restofleet.server.domain.rule

import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantRepository

/** Заявка на переопределение (`POST`/`PUT /alert-rules`). [expectedVersion] обязателен только при изменении. */
data class AlertRuleWrite(
    val rule: RuleId,
    val scope: RuleScope,
    val ref: String,
    val enabled: Boolean,
    val params: Map<String, Double>,
    val durationSec: Int,
    val workHoursOnly: Boolean,
    val expectedVersion: Long? = null,
)

/** Проверка переопределения по каталогу (реш. 619, 656): область, параметры и пределы, длительность, часы. */
class AlertRuleValidator(private val restaurants: RestaurantRepository) {
    suspend fun validate(write: AlertRuleWrite): ServerError? {
        val spec = RuleCatalog.spec(write.rule)
        val byKey = spec.params.associateBy { it.key }
        val badParam = write.params.entries.firstOrNull { (key, value) ->
            val p = byKey[key]
            p == null || value !in p.min..p.max || (p.type == "int" && value % 1.0 != 0.0)
        }
        return when {
            badParam != null -> ServerError.Validation("params.${badParam.key}", "out_of_range")
            write.durationSec !in 0..MAX_DURATION_SEC -> ServerError.Validation("durationSec", "out_of_range")
            write.durationSec > 0 && !spec.supportsDuration -> ServerError.Validation("durationSec", "not_supported")
            write.workHoursOnly && !spec.supportsWorkHours -> ServerError.Validation("workHoursOnly", "not_supported")
            else -> scopeError(write)
        }
    }

    private suspend fun scopeError(write: AlertRuleWrite): ServerError? = when (write.scope) {
        RuleScope.GLOBAL -> ServerError.Validation("ref", "must_be_dash").takeIf { write.ref != GLOBAL_REF }
        RuleScope.ROLE ->
            ServerError.Validation("ref", "unknown_role").takeIf { DeviceRole.fromCode(write.ref) == null }
        RuleScope.RESTAURANT -> ServerError.NotFound("restaurant", write.ref)
            .takeIf { restaurants.findById(RestaurantId(write.ref)) == null }
    }

    companion object {
        const val GLOBAL_REF = "-"
        const val MAX_DURATION_SEC = 86_400
    }
}
