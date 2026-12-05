package ru.restofleet.server.domain.rule

import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.restaurant.RestaurantId

/** Числовой параметр правила: [type] — `int` | `number`, пределы и умолчание каталога. */
data class RuleParamSpec(val key: String, val type: String, val min: Double, val max: Double, val default: Double)

/** Описание правила каталога (FR-BE-32, реш. 619). */
data class RuleSpec(
    val rule: RuleId,
    val title: String,
    val params: List<RuleParamSpec> = emptyList(),
    val supportsDuration: Boolean = true,
    val supportsWorkHours: Boolean = true,
    val defaultWorkHoursOnly: Boolean = false,
)

/**
 * Каталог R-01…R-12 (реш. 619, 656). Пороги, которые проверяет агент (заряд, температура, `fgAbsentMin`), задаются
 * профилем параметров (`thresholds`), а не редактором правил; здесь — серверные параметры (R-06, R-10, R-12),
 * включение, длительность и «только в рабочие часы». R-04 по умолчанию — только в рабочие часы.
 */
object RuleCatalog {
    const val FREE_MB_ENTER = "freeMbEnter"
    const val FREE_MB_EXIT = "freeMbExit"
    const val P95_MS = "p95Ms"
    const val MIN_SAMPLES = "minSamples"
    const val DELTA_MIN = "deltaMin"
    private const val INT = "int"

    val specs: List<RuleSpec> = listOf(
        RuleSpec(RuleId.R01, "Устройство офлайн"),
        RuleSpec(RuleId.R02, "Низкий заряд и не на зарядке"),
        RuleSpec(RuleId.R03, "Перегрев"),
        RuleSpec(RuleId.R04, "Рабочее приложение не на экране", defaultWorkHoursOnly = true),
        RuleSpec(RuleId.R05, "Цель проверки недоступна"),
        RuleSpec(
            RuleId.R06, "Мало свободного места",
            listOf(
                RuleParamSpec(FREE_MB_ENTER, INT, 50.0, 100_000.0, 500.0),
                RuleParamSpec(FREE_MB_EXIT, INT, 50.0, 100_000.0, 600.0),
            ),
        ),
        RuleSpec(RuleId.R07, "Сетевой инцидент ресторана", supportsDuration = false, supportsWorkHours = false),
        RuleSpec(RuleId.R08, "Бэкенд недоступен глобально", supportsDuration = false, supportsWorkHours = false),
        RuleSpec(RuleId.R09, "Бэкенд недоступен локально", supportsDuration = false, supportsWorkHours = false),
        RuleSpec(
            RuleId.R10, "Деградация ответа бэкенда",
            listOf(
                RuleParamSpec(P95_MS, INT, 200.0, 60_000.0, 2_000.0),
                RuleParamSpec(MIN_SAMPLES, INT, 1.0, 1_000.0, 10.0),
            ),
            supportsDuration = false, supportsWorkHours = false,
        ),
        RuleSpec(RuleId.R11, "Устаревшая версия приложения", supportsDuration = false),
        RuleSpec(
            RuleId.R12, "Тень не применена",
            listOf(RuleParamSpec(DELTA_MIN, INT, 1.0, 1_440.0, 10.0)),
            supportsDuration = false,
        ),
    )

    fun spec(rule: RuleId): RuleSpec = specs.first { it.rule == rule }
}

/** Область переопределения правила; приоритет «ресторан > роль > глобально > каталог» (реш. 619). */
enum class RuleScope(val code: String) {
    GLOBAL("global"),
    RESTAURANT("restaurant"),
    ROLE("role"),
    ;

    companion object {
        fun fromCode(code: String?): RuleScope? = entries.firstOrNull { it.code == code }
    }
}

/** Переопределение (`alert_rules`): у глобального [ref] = `-`. */
data class AlertRuleOverride(
    val id: String,
    val rule: RuleId,
    val scope: RuleScope,
    val ref: String,
    val enabled: Boolean,
    val params: Map<String, Double>,
    val durationSec: Int,
    val workHoursOnly: Boolean,
    val version: Long,
    val updatedAt: Long,
    val updatedBy: String,
)

/** Итоговые настройки правила для устройства. */
data class RuleSettings(
    val enabled: Boolean,
    val params: Map<String, Double>,
    val durationSec: Int,
    val workHoursOnly: Boolean,
) {
    fun param(key: String): Double? = params[key]
}

/** Порт `alert_rules`. Только в транзакции. */
interface AlertRuleRepository {
    suspend fun list(rule: RuleId? = null): List<AlertRuleOverride>

    suspend fun find(id: String): AlertRuleOverride?

    suspend fun insert(rule: AlertRuleOverride)

    /**
     * Обновление с проверкой версии атомарно (RV-15, реш. 773): только если в БД всё ещё [expectedVersion]; `false` —
     * параллельная правка.
     */
    suspend fun update(rule: AlertRuleOverride, expectedVersion: Long): Boolean

    suspend fun delete(id: String)
}

/**
 * Настройки правила устройства (реш. 619): умолчание каталога ← глобальное ← роль ← ресторан; параметры сливаются
 * по ключам, остальное берётся с самого конкретного уровня, где переопределение есть. Чистая функция над списком
 * переопределений (их десятки — читаются целиком).
 */
class RuleSettingsResolver(overrides: List<AlertRuleOverride>) {
    private val byRule = overrides.groupBy { it.rule }

    fun resolve(rule: RuleId, restaurantId: RestaurantId?, role: DeviceRole?): RuleSettings {
        val spec = RuleCatalog.spec(rule)
        val levels = byRule[rule].orEmpty().let { list ->
            listOfNotNull(
                list.firstOrNull { it.scope == RuleScope.GLOBAL },
                role?.let { r -> list.firstOrNull { it.scope == RuleScope.ROLE && it.ref == r.code } },
                restaurantId?.let { id -> list.firstOrNull { it.scope == RuleScope.RESTAURANT && it.ref == id.value } },
            )
        }
        val base = RuleSettings(true, spec.params.associate { it.key to it.default }, 0, spec.defaultWorkHoursOnly)
        return levels.fold(base) { acc, o ->
            RuleSettings(o.enabled, acc.params + o.params, o.durationSec, o.workHoursOnly)
        }
    }
}
