package ru.restofleet.server.domain.profile

import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.server.domain.shadow.DesiredDefaults
import ru.restofleet.server.domain.shadow.DesiredKeys
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowMerge
import ru.restofleet.shared.shadow.ShadowValue
import ru.restofleet.shared.shadow.WorkSchedule

/**
 * Область слоя профиля (FR-BE-22, реш. 618, 653): слои сливаются в порядке объявления — глобальный, роль, ресторан,
 * устройство (ресторан главнее роли, как у правил, реш. 619).
 */
enum class ProfileScope(val code: String) {
    GLOBAL("global"),
    ROLE("role"),
    RESTAURANT("restaurant"),
    DEVICE("device"),
    ;

    companion object {
        fun fromCode(code: String?): ProfileScope? = entries.firstOrNull { it.code == code }
    }
}

/** Ключ слоя: у глобального [ref] = [GLOBAL_REF] (реш. 635). */
data class ProfileKey(val scope: ProfileScope, val ref: String) {
    companion object {
        const val GLOBAL_REF = "-"
        val GLOBAL = ProfileKey(ProfileScope.GLOBAL, GLOBAL_REF)
    }
}

/** Слой профиля: частичный `desired` ([ShadowLayer]: значения и удаления), версия — для оптимистичной блокировки. */
data class ParamProfile(
    val key: ProfileKey,
    val layer: ShadowLayer,
    val version: Long,
    val updatedAt: Long,
    val updatedBy: String,
)

/** Порт `param_profiles`. Только в транзакции. */
interface ParamProfileRepository {
    suspend fun find(key: ProfileKey): ParamProfile?

    suspend fun list(scope: ProfileScope? = null): List<ParamProfile>

    suspend fun upsert(profile: ParamProfile)

    /**
     * Запись с проверкой версии атомарно (RV-15, реш. 773): [expectedVersion] 0 — вставка, если слоя ещё нет; иначе —
     * обновление, только если в БД всё ещё [expectedVersion]. `false` — конфликт (параллельная правка).
     */
    suspend fun saveVersioned(profile: ParamProfile, expectedVersion: Long): Boolean
}

/** Слой, участвовавший в итоговом `desired`, и ключи корня, которые он задал или удалил. */
data class AppliedLayer(val key: ProfileKey, val keys: Set<String>)

/** Итоговый `desired` устройства: [published] — без серверных ключей, [full] — с ними (R-11). */
data class ResolvedDesired(val published: ShadowDocument, val full: ShadowDocument, val layers: List<AppliedLayer>)

/**
 * Итоговый `desired` (реш. 618, 653): `global ⊕ role ⊕ restaurant ⊕ device` ([ShadowMerge]), профиль роли без записи
 * в БД —
 * умолчание роли из конфигурации ([DesiredDefaults]); затем рабочие часы и пояс ресторана; серверные ключи
 * ([DesiredKeys.SERVER_ONLY]) в публикуемый `desired` не идут. Вызывается в транзакции.
 */
class DesiredResolver(
    private val profiles: ParamProfileRepository,
    private val restaurants: RestaurantRepository,
    private val defaults: DesiredDefaults,
) {
    /** Новый кэш слоёв на проход пересчёта (RV-16); [overrides] — несохранённые слои. */
    fun cache(overrides: Map<ProfileKey, ShadowLayer> = emptyMap(), bulkDevices: Boolean = false) =
        LayerCache(profiles, restaurants, overrides, bulkDevices)

    suspend fun resolve(
        device: Device,
        includeDevice: Boolean = true,
        cache: LayerCache = cache(),
    ): ResolvedDesired {
        val keys = listOfNotNull(
            ProfileKey.GLOBAL,
            ProfileKey(ProfileScope.ROLE, device.role.code),
            ProfileKey(ProfileScope.RESTAURANT, device.restaurantId.value),
            ProfileKey(ProfileScope.DEVICE, device.id.value).takeIf { includeDevice },
        )
        val layers = keys.map { key ->
            val layer = cache.layer(key)
                ?: if (key.scope == ProfileScope.ROLE) ShadowLayer(defaults.forRole(device.role)) else null
            key to layer
        }
        val merged = ShadowMerge.merge(layers.mapNotNull { it.second })
        val restaurant = cache.restaurant(device.restaurantId)
        val full = ShadowDocument(merged.fields + restaurant?.workHours.toFields(restaurant?.timezone))
        return ResolvedDesired(
            published = ShadowDocument(full.fields - DesiredKeys.SERVER_ONLY),
            full = full,
            layers = layers.map { (key, layer) -> AppliedLayer(key, layer?.keys.orEmpty()) },
        )
    }

    private fun WorkSchedule?.toFields(timezone: String?): Map<String, ShadowValue> {
        if (this == null || timezone == null) return emptyMap()
        val days = days.mapValues { (_, intervals) ->
            ShadowValue.List(
                intervals.map {
                    ShadowValue.Obj(mapOf("from" to ShadowValue.Str(it.from), "to" to ShadowValue.Str(it.to)))
                },
            )
        }
        return mapOf(
            DesiredKeys.WORK_HOURS to ShadowValue.Obj(mapOf("days" to ShadowValue.Obj(days))),
            DesiredKeys.TIMEZONE to ShadowValue.Str(timezone),
        )
    }
}

/** Отчёт «применено X из Y» (реш. 618, 640): причины — `offline`, `not_applied`, `delta`, `errors`. */
data class AppliedReport(
    val applied: Int,
    val total: Int,
    val pending: List<PendingDevice>,
    val errors: List<String>,
)

data class PendingDevice(val device: Device, val reason: String)

object PendingReasons {
    const val OFFLINE = "offline"
    const val NOT_APPLIED = "not_applied"
    const val DELTA = "delta"
    const val ERRORS = "errors"
}
