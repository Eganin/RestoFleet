package ru.restofleet.server.domain.audit

import ru.restofleet.server.domain.access.Principal
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.TimeRange
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowValue

/** Кто сделал действие (реш. 615): у неудачного входа [userId] пуст, у служебных действий (seed) — [SYSTEM]. */
data class AuditActor(val userId: String?, val login: String, val role: String) {
    companion object {
        val SYSTEM = AuditActor(null, "system", "system")

        fun of(principal: Principal) = AuditActor(principal.userId, principal.login, principal.role.code)

        /** Только логин (вызовы без пользователя запроса — старые тесты, CLI). */
        fun ofLogin(login: String) = AuditActor(null, login, "")
    }
}

/** Действия аудита (совпадают с `AuditActions` протокола — сверяет тест `server:api`). */
object AuditActions {
    const val LOGIN = "auth.login"
    const val LOGIN_FAILED = "auth.login_failed"
    const val LOGOUT = "auth.logout"
    const val RESTAURANT_CREATE = "restaurant.create"
    const val RESTAURANT_UPDATE = "restaurant.update"
    const val SHADOW_UPDATE = "shadow.update"
    const val DEVICE_DECOMMISSION = "device.decommission"
    const val COMMAND_SEND = "command.send"
    const val COMMAND_CONFIRM_REQUEST = "command.confirm_request"
    const val GROUP_COMMAND_SEND = "group_command.send"
    const val ALERT_ACKNOWLEDGE = "alert.acknowledge"
    const val ALERT_RESOLVE = "alert.resolve"
    const val INCIDENT_ACKNOWLEDGE = "incident.acknowledge"
    const val PROVISIONING_ISSUE = "provisioning.issue"
    const val CERTIFICATE_ISSUE = "certificate.issue"
    const val PROFILE_UPDATE = "profile.update"
    const val RULE_CREATE = "rule.create"
    const val RULE_UPDATE = "rule.update"
    const val RULE_DELETE = "rule.delete"
    const val USER_UPSERT = "user.upsert"
    const val USER_DISABLE = "user.disable"

    val ALL: List<String> = listOf(
        LOGIN, LOGIN_FAILED, LOGOUT, RESTAURANT_CREATE, RESTAURANT_UPDATE, SHADOW_UPDATE, DEVICE_DECOMMISSION,
        COMMAND_SEND, COMMAND_CONFIRM_REQUEST, GROUP_COMMAND_SEND, ALERT_ACKNOWLEDGE, ALERT_RESOLVE,
        INCIDENT_ACKNOWLEDGE, PROVISIONING_ISSUE, CERTIFICATE_ISSUE, PROFILE_UPDATE, RULE_CREATE, RULE_UPDATE,
        RULE_DELETE, USER_UPSERT, USER_DISABLE,
    )
}

/** Типы объектов аудита (совпадают с `AuditObjectTypes` протокола). */
object AuditObjects {
    const val USER = "user"
    const val RESTAURANT = "restaurant"
    const val DEVICE = "device"
    const val COMMAND = "command"
    const val GROUP_COMMAND = "group_command"
    const val ALERT = "alert"
    const val INCIDENT = "incident"
    const val PROVISIONING_TOKEN = "provisioning_token"
    const val PROFILE = "profile"
    const val RULE = "rule"
    val ALL: List<String> = listOf(
        USER, RESTAURANT, DEVICE, COMMAND, GROUP_COMMAND, ALERT, INCIDENT, PROVISIONING_TOKEN, PROFILE, RULE,
    )
}

/** Запись аудита (FR-BE-53): [details] — подробности без секретов (кодов, токенов, паролей). */
data class AuditRecord(
    val id: String,
    val ts: Long,
    val actor: AuditActor,
    val action: String,
    val objectType: String,
    val objectId: String?,
    val summary: String,
    val details: ShadowDocument = ShadowDocument.EMPTY,
)

/** `GET /audit`: [login] — точный логин, интервал `[from, to)`. */
data class AuditFilter(
    val range: TimeRange = TimeRange(),
    val login: String? = null,
    val action: String? = null,
    val objectType: String? = null,
    val objectId: String? = null,
)

/** Порт `audit_log`. Только в транзакции; записи не меняются и не удаляются (реш. 615). */
interface AuditRepository {
    suspend fun append(record: AuditRecord)

    /** Новые сначала. */
    suspend fun list(filter: AuditFilter, page: PageRequest): List<AuditRecord>
}

/**
 * Запись аудита **внутри транзакции изменения** (реш. 615): откат изменения откатывает и запись. Сводка обрезается до
 * [SUMMARY_MAX] символов.
 */
class AuditTrail(
    private val repository: AuditRepository,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    @Suppress("LongParameterList")
    suspend fun record(
        actor: AuditActor,
        action: String,
        objectType: String,
        objectId: String?,
        summary: String,
        details: ShadowDocument = ShadowDocument.EMPTY,
    ) {
        repository.append(
            AuditRecord(
                ids.newId(), clock.nowMillis(), actor, action, objectType, objectId, summary.take(SUMMARY_MAX), details,
            ),
        )
    }

    companion object {
        const val SUMMARY_MAX = 500

        /** Подробности «поле → {from, to}» для изменённых полей (правка ресторана). */
        fun diff(before: Map<String, String>, after: Map<String, String>): ShadowDocument = ShadowDocument(
            after.filter { (key, value) -> before[key] != value }.mapValues { (key, value) ->
                ShadowValue.Obj(
                    listOfNotNull(
                        before[key]?.let { "from" to ShadowValue.Str(it) },
                        "to" to ShadowValue.Str(value),
                    ).toMap(),
                )
            },
        )

        fun details(vararg pairs: Pair<String, String?>): ShadowDocument =
            ShadowDocument(pairs.mapNotNull { (k, v) -> v?.let { k to ShadowValue.Str(it) } }.toMap())
    }
}
