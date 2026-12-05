package ru.restofleet.server.domain.auth.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.auth.SessionIssuer
import ru.restofleet.server.domain.auth.SessionTokens
import ru.restofleet.server.domain.auth.UserRepository
import ru.restofleet.server.domain.common.PasswordHasher
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/**
 * `POST /auth/login` (FR-BE-52, реш. 216): bcrypt-проверка, access JWT + refresh. Неизвестный логин проверяется против
 * фиктивного хэша — время ответа не выдаёт, существует ли логин. Ошибка всегда [ServerError.Unauthorized].
 */
class Login(
    private val users: UserRepository,
    private val sessions: SessionIssuer,
    private val hasher: PasswordHasher,
    private val tx: TransactionRunner,
    private val clock: Clock,
    private val audit: AuditTrail,
) {
    private val dummyHash: String by lazy { hasher.hash(DUMMY_PASSWORD) }

    suspend operator fun invoke(login: String, password: String): Outcome<SessionTokens, ServerError> {
        val name = login.trim()
        val result = tx.transactional<SessionTokens, ServerError> {
            val user = users.findByLogin(name)
            val ok = hasher.verify(password, user?.passwordHash ?: dummyHash) && user != null
            // Заблокированный (реш. 767) — тот же отказ, что и неверный пароль: признак блокировки не раскрывается
            if (user == null || !ok || user.disabledAt != null) {
                Outcome.Failure(ServerError.Unauthorized)
            } else {
                audit.record(
                    AuditActor(user.id, user.login, user.role), AuditActions.LOGIN, AuditObjects.USER, user.id,
                    "Вход ${user.login}",
                )
                Outcome.Success(sessions.issue(user, clock.nowMillis()))
            }
        }
        if (result is Outcome.Failure) {
            // Отдельной транзакцией (отказ откатил основную); только логин, без пароля (реш. 615)
            tx.inTransaction {
                audit.record(
                    AuditActor(null, name.take(LOGIN_MAX), ""), AuditActions.LOGIN_FAILED, AuditObjects.USER, null,
                    "Неудачный вход",
                )
            }
        }
        return result
    }

    private companion object {
        const val DUMMY_PASSWORD = "restofleet-timing-equalizer"
        const val LOGIN_MAX = 64
    }
}
