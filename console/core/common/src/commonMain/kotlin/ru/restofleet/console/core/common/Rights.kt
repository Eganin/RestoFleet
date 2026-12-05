package ru.restofleet.console.core.common

import ru.restofleet.shared.protocol.rest.console.PermissionCodes

/**
 * Коды прав для UI и разделов (реш. 671): тонкое зеркало `PermissionCodes`. Слой presentation не импортирует контракт
 * REST (Konsist), поэтому берёт коды отсюда; значения — те же константы, расхождения невозможны.
 */
object Rights {
    const val DEVICE_READ = PermissionCodes.DEVICE_READ
    const val DEVICE_DECOMMISSION = PermissionCodes.DEVICE_DECOMMISSION
    const val SHADOW_WRITE = PermissionCodes.SHADOW_WRITE
    const val COMMAND_SEND = PermissionCodes.COMMAND_SEND
    const val COMMAND_SEND_DANGEROUS = PermissionCodes.COMMAND_SEND_DANGEROUS
    const val COMMAND_GROUP = PermissionCodes.COMMAND_GROUP
    const val ALERT_READ = PermissionCodes.ALERT_READ
    const val ALERT_MANAGE = PermissionCodes.ALERT_MANAGE
    const val INCIDENT_READ = PermissionCodes.INCIDENT_READ
    const val INCIDENT_MANAGE = PermissionCodes.INCIDENT_MANAGE
    const val SUMMARY_READ = PermissionCodes.SUMMARY_READ
    const val RESTAURANT_READ = PermissionCodes.RESTAURANT_READ
    const val RESTAURANT_WRITE = PermissionCodes.RESTAURANT_WRITE
    const val PROVISIONING_ISSUE = PermissionCodes.PROVISIONING_ISSUE
    const val PROFILE_READ = PermissionCodes.PROFILE_READ
    const val PROFILE_WRITE = PermissionCodes.PROFILE_WRITE
    const val PROFILE_WRITE_GLOBAL = PermissionCodes.PROFILE_WRITE_GLOBAL
    const val RULE_READ = PermissionCodes.RULE_READ
    const val RULE_WRITE = PermissionCodes.RULE_WRITE
    const val AVAILABILITY_READ = PermissionCodes.AVAILABILITY_READ
    const val REPORT_READ = PermissionCodes.REPORT_READ
    const val AUDIT_READ = PermissionCodes.AUDIT_READ
}
