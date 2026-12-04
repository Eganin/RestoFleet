package ru.restofleet.shared.protocol.rest.console

import kotlinx.serialization.Serializable

/**
 * `GET /me` (FR-BE-52, реш. 612): текущий пользователь и его права. Консоль политику не дублирует — видимость и
 * доступность действий считает по [permissions]. [restaurantIds] — рестораны наблюдателя (у admin и support пусто:
 * доступны все).
 */
@Serializable
data class MeDto(
    val userId: String,
    val login: String,
    val role: String,
    val restaurantIds: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
)

/** Роли пользователей консоли (реш. 612). */
object UserRoleCodes {
    const val ADMIN = "admin"
    const val SUPPORT = "support"
    const val OBSERVER = "observer"
    val ALL: List<String> = listOf(ADMIN, SUPPORT, OBSERVER)
}

/**
 * Коды прав (реш. 612, 634): `<объект>.<действие>`. Таблица «роль → права» — `AccessPolicy` бэкенда (ДМ2);
 * observer дополнительно ограничен своими ресторанами (чужое — 404).
 */
object PermissionCodes {
    const val DEVICE_READ = "device.read"
    const val DEVICE_DECOMMISSION = "device.decommission"
    const val SHADOW_WRITE = "shadow.write"
    const val COMMAND_SEND = "command.send"
    const val COMMAND_SEND_DANGEROUS = "command.send_dangerous"
    const val COMMAND_GROUP = "command.group"
    const val ALERT_READ = "alert.read"
    const val ALERT_MANAGE = "alert.manage"
    const val INCIDENT_READ = "incident.read"
    const val INCIDENT_MANAGE = "incident.manage"
    const val SUMMARY_READ = "summary.read"
    const val RESTAURANT_READ = "restaurant.read"
    const val RESTAURANT_WRITE = "restaurant.write"
    const val PROVISIONING_ISSUE = "provisioning.issue"
    const val PROFILE_READ = "profile.read"
    const val PROFILE_WRITE = "profile.write"
    const val PROFILE_WRITE_GLOBAL = "profile.write_global"
    const val RULE_READ = "rule.read"
    const val RULE_WRITE = "rule.write"
    const val AVAILABILITY_READ = "availability.read"
    const val REPORT_READ = "report.read"
    const val AUDIT_READ = "audit.read"

    val ALL: List<String> = listOf(
        DEVICE_READ, DEVICE_DECOMMISSION, SHADOW_WRITE, COMMAND_SEND, COMMAND_SEND_DANGEROUS, COMMAND_GROUP,
        ALERT_READ, ALERT_MANAGE, INCIDENT_READ, INCIDENT_MANAGE, SUMMARY_READ, RESTAURANT_READ, RESTAURANT_WRITE,
        PROVISIONING_ISSUE, PROFILE_READ, PROFILE_WRITE, PROFILE_WRITE_GLOBAL, RULE_READ, RULE_WRITE,
        AVAILABILITY_READ, REPORT_READ, AUDIT_READ,
    )
}
