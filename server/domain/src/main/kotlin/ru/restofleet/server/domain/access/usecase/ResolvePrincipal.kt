package ru.restofleet.server.domain.access.usecase

import ru.restofleet.server.domain.access.Principal
import ru.restofleet.server.domain.access.PrincipalEntry
import ru.restofleet.server.domain.access.Role
import ru.restofleet.server.domain.access.UserRestaurantRepository
import ru.restofleet.server.domain.auth.User
import ru.restofleet.server.domain.auth.UserRepository
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.shared.kernel.Clock
import java.util.concurrent.ConcurrentHashMap

/**
 * Пользователь запроса из access-токена (реш. 612, 767): токен лишь называет пользователя — роль, блокировка, «эпоха
 * сессий» и рестораны наблюдателя читаются из БД через кэш на [CACHE_TTL_MS]. Любое изменение (CLI в другом процессе,
 * смена роли, пароля, привязки, блокировка) действует ≤ 30 с: `null` (401), если пользователя нет, он заблокирован,
 * роль в токене не совпадает с ролью в БД или токен выпущен раньше [User.sessionsValidAfter]. WebSocket проверяет
 * пользователя тем же вызовом каждые `expiryCheckMillis` (RV-1).
 */
class ResolvePrincipal(
    private val users: UserRepository,
    private val userRestaurants: UserRestaurantRepository,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    private val cache = ConcurrentHashMap<String, PrincipalEntry>()

    /** [issuedAt] — `iat` токена, мс (точность JWT — секунда); `null` — токен без `iat`. */
    suspend operator fun invoke(userId: String, login: String, roleCode: String?, issuedAt: Long?): Principal? {
        val claimed = Role.fromCode(roleCode) ?: return null
        val entry = entryOf(userId)
        val user = entry.user
        val validAfter = user?.sessionsValidAfter
        val stale = validAfter != null && (issuedAt == null || issuedAt / MS_PER_SEC < validAfter / MS_PER_SEC)
        return when {
            user == null || user.disabledAt != null || stale -> null
            user.role != claimed.code -> null
            else -> Principal(userId, login, claimed, if (claimed == Role.OBSERVER) entry.restaurants else emptySet())
        }
    }

    private suspend fun entryOf(userId: String): PrincipalEntry {
        val now = clock.nowMillis()
        cache[userId]?.takeIf { now - it.readAt < CACHE_TTL_MS }?.let { return it }
        val entry = tx.inTransaction {
            val user = users.findById(userId)
            val observer = user?.role == Role.OBSERVER.code
            val restaurants = if (observer) userRestaurants.restaurantsOf(userId) else emptySet()
            PrincipalEntry(user, restaurants, now)
        }
        cache[userId] = entry
        return entry
    }

    private companion object {
        const val CACHE_TTL_MS = 30_000L
        const val MS_PER_SEC = 1_000L
    }
}
