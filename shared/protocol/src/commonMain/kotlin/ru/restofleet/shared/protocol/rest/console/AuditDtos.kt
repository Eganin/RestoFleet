package ru.restofleet.shared.protocol.rest.console

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Запись аудита (FR-BE-53, реш. 615): `GET /audit` — admin и support, новые сначала, `limit`/`offset`. [userId] пуст
 * у неудачного входа; [details] — подробности без секретов (для правки ресторана — `{поле: {from, to}}`).
 */
@Serializable
data class AuditRecordDto(
    val id: String,
    val ts: Long,
    val userId: String? = null,
    val login: String,
    val role: String,
    val action: String,
    val objectType: String,
    val objectId: String? = null,
    val summary: String,
    val details: JsonObject = JsonObject(emptyMap()),
)

/** Действия аудита (реш. 615). */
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

/** Типы объектов аудита (`objectType`; по ним консоль строит переход к объекту). */
object AuditObjectTypes {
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
