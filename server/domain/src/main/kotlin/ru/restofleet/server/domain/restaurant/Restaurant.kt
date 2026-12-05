package ru.restofleet.server.domain.restaurant

import ru.restofleet.shared.shadow.WorkSchedule

/** Идентификатор ресторана (UUID строкой). */
@JvmInline
value class RestaurantId(val value: String)

/** Ресторан сети (FR-BE-01, `1-coursework.md` 4.4). [code] уникален; по нему же идёт upsert dev-seed. */
data class Restaurant(
    val id: RestaurantId,
    val code: String,
    val name: String,
    val city: String,
    val address: String,
    /** IANA-зона, например `Europe/Moscow`. */
    val timezone: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Рабочие часы (FR-CN-15, реш. 620, 631); `null` — открыт всегда. */
    val workHours: WorkSchedule? = null,
)

/** Поля нового ресторана (`POST /restaurants`, seed). */
data class RestaurantDraft(
    val code: String,
    val name: String,
    val city: String,
    val address: String,
    val timezone: String,
    val workHours: WorkSchedule? = null,
)

/** Частичное изменение (`PATCH /restaurants/{id}`): `null` — поле не меняется; код неизменяем (реш. 620). */
data class RestaurantPatch(
    val name: String? = null,
    val city: String? = null,
    val address: String? = null,
    val timezone: String? = null,
    val workHours: WorkSchedule? = null,
    /** Сбросить рабочие часы (открыт всегда, реш. 655). */
    val clearWorkHours: Boolean = false,
)

/** Порт хранилища ресторанов. Только внутри транзакции ([ru.restofleet.server.domain.common.TransactionRunner]). */
interface RestaurantRepository {
    suspend fun insert(restaurant: Restaurant)

    suspend fun update(restaurant: Restaurant)

    suspend fun findById(id: RestaurantId): Restaurant?

    suspend fun findByCode(code: String): Restaurant?

    /** Все рестораны по `code` (их десятки, К); пагинация — в Д. */
    suspend fun list(): List<Restaurant>
}

/** Итог upsert: ресторан и был ли он создан. */
data class UpsertedRestaurant(val restaurant: Restaurant, val created: Boolean)

/** Поля ресторана для аудита правок (реш. 615): «поле → значение». */
internal fun Restaurant.auditFields(): Map<String, String> = mapOf(
    "code" to code, "name" to name, "city" to city, "address" to address, "timezone" to timezone,
    "workHours" to (workHours?.days?.toSortedMap()?.entries?.joinToString("; ") { (day, intervals) ->
        "$day " + intervals.joinToString(",") { "${it.from}-${it.to}" }
    } ?: ""),
)
