package ru.restofleet.server.domain.auth.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.auth.RefreshTokenRepository
import ru.restofleet.server.domain.auth.UserRepository
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/**
 * CLI `user-disable` (RV-2, реш. 767): блокировка пользователя — вход и обновление сессии отказывают, refresh-токены
 * отзываются, access-токены перестают действовать ≤ 30 с (кэш `ResolvePrincipal`), живой WebSocket закрывается при
 * ближайшей проверке. Снимает блокировку повторный `user` (upsert). В аудите — `user.disable` от `system`.
 */
class DisableUser(
    private val users: UserRepository,
    private val refreshTokens: RefreshTokenRepository,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(login: String): Outcome<Unit, ServerError> = tx.transactional {
        val name = login.trim()
        val user = users.findByLogin(name) ?: return@transactional Outcome.Failure(ServerError.NotFound("user", name))
        val now = clock.nowMillis()
        users.setDisabled(user.id, now)
        users.invalidateSessions(user.id, now)
        refreshTokens.revokeAll(user.id, now)
        audit.record(
            AuditActor.SYSTEM, AuditActions.USER_DISABLE, AuditObjects.USER, user.id, "Блокировка ${user.login}",
            AuditTrail.details("login" to user.login),
        )
        Outcome.Success(Unit)
    }
}
