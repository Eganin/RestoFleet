package ru.restofleet.server.domain.access.usecase

import ru.restofleet.server.domain.access.Principal
import ru.restofleet.server.domain.access.Role
import ru.restofleet.server.domain.access.UserRestaurantRepository
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.kernel.Clock
import java.util.concurrent.ConcurrentHashMap

/**
 * Пользователь запроса из claims access-токена (реш. 612): роль — из токена, рестораны наблюдателя — из БД при каждом
 * запросе через кэш на [CACHE_TTL_MS] (смена привязки доходит за ≤ 30 с). Неизвестная роль — `null` (401).
 */
class ResolvePrincipal(
    private val userRestaurants: UserRestaurantRepository,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    /** userId → (рестораны, когда прочитаны). */
    private val cache = ConcurrentHashMap<String, Pair<Set<RestaurantId>, Long>>()

    suspend operator fun invoke(userId: String, login: String, roleCode: String?): Principal? {
        val role = Role.fromCode(roleCode) ?: return null
        val restaurants = if (role == Role.OBSERVER) restaurantsOf(userId) else emptySet()
        return Principal(userId, login, role, restaurants)
    }

    private suspend fun restaurantsOf(userId: String): Set<RestaurantId> {
        val now = clock.nowMillis()
        cache[userId]?.takeIf { now - it.second < CACHE_TTL_MS }?.let { return it.first }
        val ids = tx.inTransaction { userRestaurants.restaurantsOf(userId) }
        cache[userId] = ids to now
        return ids
    }

    private companion object {
        const val CACHE_TTL_MS = 30_000L
    }
}
