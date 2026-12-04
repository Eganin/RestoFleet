package ru.restofleet.server.domain.auth.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.auth.UserRepository
import ru.restofleet.server.domain.auth.RefreshTokenRepository
import ru.restofleet.server.domain.common.SecretDigest
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.realtime.EventBus
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.shared.kernel.Clock

/**
 * `POST /auth/logout` (реш. 417, 438): отзывает семейство refresh-токена — сессию этого входа; другие входы того же
 * пользователя живут. Неизвестный, погашенный или пустой токен — ничего не делает: результат всегда одинаков, по нему
 * нельзя узнать, был ли токен действителен.
 */
class Logout(
    private val refreshTokens: RefreshTokenRepository,
    private val digest: SecretDigest,
    private val tx: TransactionRunner,
    private val clock: Clock,
    private val bus: EventBus,
    private val users: UserRepository,
    private val audit: AuditTrail,
) {
    suspend operator fun invoke(refreshToken: String) {
        if (refreshToken.isBlank() || refreshToken.length > MAX_TOKEN) return
        val hash = digest.sha256(refreshToken)
        val userId = tx.inTransaction {
            refreshTokens.findByHash(hash)?.also { token ->
                refreshTokens.revokeFamily(token.familyId, clock.nowMillis())
                users.findById(token.userId)?.let { user ->
                    audit.record(
                        AuditActor(user.id, user.login, user.role), AuditActions.LOGOUT, AuditObjects.USER, user.id,
                        "Выход ${user.login}",
                    )
                }
            }?.userId
        }
        // После commit: WebSocket пользователя закрываются (RV-15)
        userId?.let { bus.publish(RealtimeEvent.SessionsRevoked(it)) }
    }

    private companion object {
        const val MAX_TOKEN = 256
    }
}
