package ru.restofleet.console.feature.restaurants.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome

/** Ручной фейк порта: запоминает вызовы, ответы задаёт тест. */
class FakeRestaurantsRepository(var all: List<Restaurant> = emptyList()) : RestaurantsRepository {
    var listResult: Outcome<List<Restaurant>, ConsoleError>? = null
    var getResult: Outcome<Restaurant, ConsoleError>? = null
    var createResult: Outcome<Restaurant, ConsoleError>? = null
    var updateResult: Outcome<Restaurant, ConsoleError>? = null
    val created = mutableListOf<RestaurantDraft>()
    val updated = mutableListOf<Pair<String, RestaurantPatch>>()
    val changeEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override suspend fun list() = listResult ?: Outcome.Success(all)

    override suspend fun get(id: String) = getResult ?: all.firstOrNull { it.id == id }?.let { Outcome.Success(it) }
        ?: Outcome.Failure(ConsoleError.NotFound)

    override suspend fun create(draft: RestaurantDraft): Outcome<Restaurant, ConsoleError> {
        created += draft
        return createResult ?: Outcome.Success(Restaurant("new", draft.code, draft.name, draft.city, draft.address, draft.timezone, draft.workHours))
    }

    override suspend fun update(id: String, patch: RestaurantPatch): Outcome<Restaurant, ConsoleError> {
        updated += id to patch
        return updateResult ?: Outcome.Success(all.first { it.id == id })
    }

    override val changes: Flow<Unit> = changeEvents
}
