package ru.restofleet.server.domain.command

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.SecretDigest
import ru.restofleet.server.domain.common.SecretGenerator
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowValue

/** Токен подтверждения (реш. 613): в БД только SHA-256; привязан к пользователю, цели и `SHA-256(type + params)`. */
data class CommandConfirmation(
    val tokenHash: String,
    val userId: String,
    val target: String,
    val payloadHash: String,
    val expiresAt: Long,
    val usedAt: Long? = null,
)

/** Порт `command_confirmations`. Только в транзакции. */
interface ConfirmationRepository {
    suspend fun insert(confirmation: CommandConfirmation)

    /** `SELECT … FOR UPDATE`: два одновременных подтверждения одним токеном — проходит одно. */
    suspend fun findForUpdate(tokenHash: String): CommandConfirmation?

    suspend fun markUsed(tokenHash: String, at: Long)
}

/** Почему токен не подошёл (412). */
object ConfirmationReasons {
    const val UNKNOWN = "unknown"
    const val USED = "used"
    const val EXPIRED = "expired"
    const val MISMATCH = "mismatch"
}

/**
 * Двухшаговое подтверждение опасных команд (FR-BE-43, реш. 613): [issue] — выпуск токена (отдельной транзакцией,
 * в аудит — `command.confirm_request`), [consume] — проверка и погашение внутри транзакции отправки. Токен —
 * 256 бит (`SecretGenerator.refreshToken`), TTL [TTL_MS], одноразовый.
 */
class CommandConfirmations(
    private val repository: ConfirmationRepository,
    private val secrets: SecretGenerator,
    private val digest: SecretDigest,
    private val audit: AuditTrail,
    private val clock: Clock,
) {
    /**
     * Вызывается в транзакции; результат — ответ 428. [qualifier] — то, что ещё определяет команду помимо цели, типа и
     * параметров (у групповой — роли и срок, реш. 766): входит в хэш; [detail] дописывается к сводке.
     */
    suspend fun issue(
        actor: AuditActor,
        target: String,
        type: String,
        params: ShadowDocument,
        qualifier: String = "",
        detail: String = "",
    ): ServerError {
        val userId = actor.userId ?: return ServerError.Validation("confirm", "no_user")
        val token = secrets.refreshToken()
        val expiresAt = clock.nowMillis() + TTL_MS
        repository.insert(
            CommandConfirmation(digest.sha256(token), userId, target, payloadHash(type, params, qualifier), expiresAt),
        )
        val summary = "$type: $target" + if (detail.isEmpty()) "" else " ($detail)"
        audit.record(
            actor, AuditActions.COMMAND_CONFIRM_REQUEST, AuditObjects.COMMAND, target, "Подтверждение $summary",
        )
        return ServerError.ConfirmationRequired(token, expiresAt, summary)
    }

    /** Вызывается в транзакции отправки: `null` — подтверждение принято и погашено. */
    suspend fun consume(
        actor: AuditActor,
        target: String,
        type: String,
        params: ShadowDocument,
        token: String,
        qualifier: String = "",
    ): ServerError.ConfirmationInvalid? {
        val hash = digest.sha256(token)
        val stored = if (token.length <= MAX_TOKEN) repository.findForUpdate(hash) else null
        val now = clock.nowMillis()
        val reason = when {
            stored == null -> ConfirmationReasons.UNKNOWN
            stored.usedAt != null -> ConfirmationReasons.USED
            stored.expiresAt <= now -> ConfirmationReasons.EXPIRED
            stored.userId != actor.userId || stored.target != target ||
                stored.payloadHash != payloadHash(type, params, qualifier) -> ConfirmationReasons.MISMATCH
            else -> null
        }
        if (reason == null) repository.markUsed(hash, now)
        return reason?.let { ServerError.ConfirmationInvalid(it) }
    }

    private fun payloadHash(type: String, params: ShadowDocument, qualifier: String): String =
        digest.sha256(
            type + "\n" + canonical(ShadowValue.Obj(params.fields)) + if (qualifier.isEmpty()) "" else "\n$qualifier",
        )

    companion object {
        const val TTL_MS = 120_000L
        private const val MAX_TOKEN = 256

        fun deviceTarget(deviceId: String) = "device:$deviceId"

        fun restaurantTarget(restaurantId: String) = "restaurant:$restaurantId"

        /** Каноническая запись параметров: ключи по алфавиту — один и тот же JSON даёт один хэш. */
        internal fun canonical(value: ShadowValue): String = when (value) {
            is ShadowValue.Num -> value.value.toString()
            is ShadowValue.Str -> "\"" + value.value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            is ShadowValue.Bool -> value.value.toString()
            is ShadowValue.List -> value.items.joinToString(",", "[", "]") { canonical(it) }
            is ShadowValue.Obj -> value.fields.toSortedMap().entries
                .joinToString(",", "{", "}") { (k, v) -> canonical(ShadowValue.Str(k)) + ":" + canonical(v) }
        }
    }
}
