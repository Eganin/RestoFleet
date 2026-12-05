package ru.restofleet.console.feature.restaurants.domain

import kotlinx.coroutines.flow.Flow
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.WorkSchedule

/**
 * Ресторан (FR-CN-03, FR-CN-15). [workHours] `null` — часы не заданы, открыт всегда (реш. 631); счётчики устройств
 * `null` — неизвестны (ответ не получен или устройств слишком много для подсчёта на клиенте).
 */
data class Restaurant(
    val id: String,
    val code: String,
    val name: String,
    val city: String,
    val address: String,
    val timezone: String = "",
    val workHours: WorkSchedule? = null,
    val devicesOnline: Int? = null,
    val devicesTotal: Int? = null,
)

/** Новый ресторан: поля после проверки и обрезки пробелов. */
data class RestaurantDraft(
    val code: String,
    val name: String,
    val city: String,
    val address: String,
    val timezone: String,
    val workHours: WorkSchedule?,
)

/** Изменение ресторана: только поля, которые меняются; код неизменяем (реш. 620). */
data class RestaurantPatch(
    val name: String? = null,
    val city: String? = null,
    val address: String? = null,
    val timezone: String? = null,
    val workHours: WorkSchedule? = null,
    /** Сбросить рабочие часы: ресторан открыт всегда (`clearWorkHours`, реш. 655). */
    val clearWorkHours: Boolean = false,
) {
    val isEmpty: Boolean get() = name == null && city == null && address == null && timezone == null && workHours == null && !clearWorkHours
}

interface RestaurantsRepository {
    suspend fun list(): Outcome<List<Restaurant>, ConsoleError>

    suspend fun get(id: String): Outcome<Restaurant, ConsoleError>

    suspend fun create(draft: RestaurantDraft): Outcome<Restaurant, ConsoleError>

    suspend fun update(id: String, patch: RestaurantPatch): Outcome<Restaurant, ConsoleError>

    /** Срабатывает после успешного создания или правки: список перезагружается. */
    val changes: Flow<Unit>
}

class LoadRestaurants(private val repository: RestaurantsRepository) {
    suspend operator fun invoke(): Outcome<List<Restaurant>, ConsoleError> = repository.list()
}

class LoadRestaurant(private val repository: RestaurantsRepository) {
    suspend operator fun invoke(id: String): Outcome<Restaurant, ConsoleError> = repository.get(id)
}

class ObserveRestaurantChanges(private val repository: RestaurantsRepository) {
    operator fun invoke(): Flow<Unit> = repository.changes
}

/** Поиск по названию, коду, городу и адресу без учёта регистра; пустой запрос возвращает всё. */
class FilterRestaurants {
    operator fun invoke(all: List<Restaurant>, query: String): List<Restaurant> {
        val q = query.trim().lowercase()
        return if (q.isEmpty()) {
            all
        } else {
            all.filter { listOf(it.name, it.code, it.city, it.address).any { f -> q in f.lowercase() } }
        }
    }
}
