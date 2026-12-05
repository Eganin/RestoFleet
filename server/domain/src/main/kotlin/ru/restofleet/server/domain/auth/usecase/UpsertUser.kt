package ru.restofleet.server.domain.auth.usecase

import ru.restofleet.server.domain.access.Role
import ru.restofleet.server.domain.access.UserRestaurantRepository
import ru.restofleet.server.domain.auth.User
import ru.restofleet.server.domain.auth.UserRepository
import ru.restofleet.server.domain.common.PasswordHasher
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.Outcome

/**
 * Пользователь из seed и CLI `user` (план 2.2, реш. 612): создаёт или обновляет пароль и роль. Наблюдателю —
 * рестораны по кодам [restaurantCodes] (заменяют прежние; неизвестный код — ошибка, ничего не меняется); у admin и
 * support список ресторанов очищается. Пароль не короче [MIN_PASSWORD] символов.
 */
class UpsertUser(
    private val users: UserRepository,
    private val userRestaurants: UserRestaurantRepository,
    private val restaurants: RestaurantRepository,
    private val hasher: PasswordHasher,
    private val tx: TransactionRunner,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        login: String,
        password: String,
        role: Role = Role.ADMIN,
        restaurantCodes: List<String> = emptyList(),
    ): Outcome<User, ServerError> {
        val name = login.trim()
        validate(name, password, role, restaurantCodes)?.let { return Outcome.Failure(it) }
        val hash = hasher.hash(password)
        return tx.transactional {
            val scope = restaurantCodes.map { code -> restaurants.findByCode(code.trim())?.id }
            if (scope.any { it == null }) {
                Outcome.Failure(ServerError.Validation("restaurants", "unknown"))
            } else {
                val user = save(name, hash, role)
                userRestaurants.replace(user.id, scope.filterNotNull().toSet<RestaurantId>())
                Outcome.Success(user)
            }
        }
    }

    private suspend fun save(login: String, hash: String, role: Role): User {
        val existing = users.findByLogin(login)
        return if (existing != null) {
            users.updatePassword(existing.id, hash)
            users.updateRole(existing.id, role.code)
            existing.copy(passwordHash = hash, role = role.code)
        } else {
            User(ids.newId(), login, hash, role.code, clock.nowMillis()).also { users.insert(it) }
        }
    }

    private fun validate(login: String, password: String, role: Role, codes: List<String>): ServerError.Validation? =
        when {
            !LOGIN.matches(login) -> ServerError.Validation("login", "invalid_format")
            password.length !in MIN_PASSWORD..MAX_PASSWORD -> ServerError.Validation("password", "length")
            codes.isNotEmpty() && role != Role.OBSERVER -> ServerError.Validation("restaurants", "observer_only")
            else -> null
        }

    private companion object {
        val LOGIN = Regex("^[A-Za-z0-9._-]{3,64}$")
        const val MIN_PASSWORD = 12
        const val MAX_PASSWORD = 72
    }
}
