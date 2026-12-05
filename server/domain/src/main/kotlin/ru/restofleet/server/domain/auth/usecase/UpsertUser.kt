package ru.restofleet.server.domain.auth.usecase

import ru.restofleet.server.domain.access.Role
import ru.restofleet.server.domain.access.UserRestaurantRepository
import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.auth.RefreshTokenRepository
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
 *
 * RV-2, RV-3 (реш. 767): смена пароля или роли отзывает все refresh-токены пользователя и делает недействительными
 * выпущенные раньше access-токены (в той же транзакции); upsert снимает блокировку `user-disable`. Каждое изменение —
 * запись `user.upsert` от `system` (логин, роль, рестораны, признак смены пароля; без пароля и хэша).
 */
@Suppress("LongParameterList")
class UpsertUser(
    private val users: UserRepository,
    private val userRestaurants: UserRestaurantRepository,
    private val restaurants: RestaurantRepository,
    private val refreshTokens: RefreshTokenRepository,
    private val hasher: PasswordHasher,
    private val audit: AuditTrail,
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
                val (user, passwordChanged) = save(name, password, hash, role)
                userRestaurants.replace(user.id, scope.filterNotNull().toSet<RestaurantId>())
                audit.record(
                    AuditActor.SYSTEM, AuditActions.USER_UPSERT, AuditObjects.USER, user.id,
                    "Пользователь ${user.login}",
                    AuditTrail.details(
                        "login" to user.login,
                        "role" to role.code,
                        "restaurants" to restaurantCodes.joinToString(",") { it.trim() },
                        "passwordChanged" to passwordChanged.toString(),
                    ),
                )
                Outcome.Success(user)
            }
        }
    }

    /** Пользователь и признак «пароль изменён» (новый пользователь — `true`). */
    private suspend fun save(login: String, password: String, hash: String, role: Role): Pair<User, Boolean> {
        val existing = users.findByLogin(login)
        val now = clock.nowMillis()
        if (existing == null) {
            val user = User(ids.newId(), login, hash, role.code, now)
            users.insert(user)
            return user to true
        }
        val passwordChanged = !hasher.verify(password, existing.passwordHash)
        val roleChanged = existing.role != role.code
        if (passwordChanged) users.updatePassword(existing.id, hash)
        if (roleChanged) users.updateRole(existing.id, role.code)
        if (existing.disabledAt != null) users.setDisabled(existing.id, null)
        if (passwordChanged || roleChanged) {
            users.invalidateSessions(existing.id, now)
            refreshTokens.revokeAll(existing.id, now)
        }
        val passwordHash = if (passwordChanged) hash else existing.passwordHash
        return existing.copy(passwordHash = passwordHash, role = role.code, disabledAt = null) to passwordChanged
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
