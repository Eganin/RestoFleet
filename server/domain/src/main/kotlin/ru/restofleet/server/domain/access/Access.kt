package ru.restofleet.server.domain.access

import ru.restofleet.server.domain.restaurant.RestaurantId

/** Роль пользователя консоли (FR-BE-52, реш. 612); [code] — значение `users.role` и claim `role` JWT. */
enum class Role(val code: String) {
    ADMIN("admin"),
    SUPPORT("support"),
    OBSERVER("observer"),
    ;

    companion object {
        fun fromCode(code: String?): Role? = entries.firstOrNull { it.code == code }
    }
}

/** Право (реш. 612, 634); [code] совпадает с `PermissionCodes` протокола (сверяет тест `server:api`). */
enum class Permission(val code: String) {
    DEVICE_READ("device.read"),
    DEVICE_DECOMMISSION("device.decommission"),
    SHADOW_WRITE("shadow.write"),
    COMMAND_SEND("command.send"),
    COMMAND_SEND_DANGEROUS("command.send_dangerous"),
    COMMAND_GROUP("command.group"),
    ALERT_READ("alert.read"),
    ALERT_MANAGE("alert.manage"),
    INCIDENT_READ("incident.read"),
    INCIDENT_MANAGE("incident.manage"),
    SUMMARY_READ("summary.read"),
    RESTAURANT_READ("restaurant.read"),
    RESTAURANT_WRITE("restaurant.write"),
    PROVISIONING_ISSUE("provisioning.issue"),
    PROFILE_READ("profile.read"),
    PROFILE_WRITE("profile.write"),
    PROFILE_WRITE_GLOBAL("profile.write_global"),
    RULE_READ("rule.read"),
    RULE_WRITE("rule.write"),
    AVAILABILITY_READ("availability.read"),
    REPORT_READ("report.read"),
    AUDIT_READ("audit.read"),
}

/**
 * Таблица «роль → права» (реш. 612) — единственная точка правды; консоль получает права через `GET /me`.
 * - admin — всё;
 * - support — чтение всего, тревоги и инциденты, безопасные команды (одиночные и групповые), `desired`, профили
 *   ресторанов и ролей, рестораны, провижининг, отчёты и аудит; без опасных команд, вывода устройств, правил и
 *   глобального профиля;
 * - observer — чтение устройств, тревог, инцидентов, сводки, ресторанов, доступности и отчётов своих ресторанов.
 */
object AccessPolicy {
    private val OBSERVER = setOf(
        Permission.DEVICE_READ, Permission.ALERT_READ, Permission.INCIDENT_READ, Permission.SUMMARY_READ,
        Permission.RESTAURANT_READ, Permission.AVAILABILITY_READ, Permission.REPORT_READ,
    )

    private val SUPPORT = OBSERVER + setOf(
        Permission.SHADOW_WRITE, Permission.COMMAND_SEND, Permission.COMMAND_GROUP, Permission.ALERT_MANAGE,
        Permission.INCIDENT_MANAGE, Permission.RESTAURANT_WRITE, Permission.PROVISIONING_ISSUE,
        Permission.PROFILE_READ, Permission.PROFILE_WRITE, Permission.RULE_READ, Permission.AUDIT_READ,
    )

    private val ADMIN = Permission.entries.toSet()

    fun permissions(role: Role): Set<Permission> = when (role) {
        Role.ADMIN -> ADMIN
        Role.SUPPORT -> SUPPORT
        Role.OBSERVER -> OBSERVER
    }

    fun allows(role: Role, permission: Permission): Boolean = permission in permissions(role)
}

/** Какие рестораны видит пользователь: все или только свои (наблюдатель, реш. 612). */
sealed interface RestaurantScope {
    fun allows(restaurantId: RestaurantId): Boolean

    data object All : RestaurantScope {
        override fun allows(restaurantId: RestaurantId): Boolean = true
    }

    data class Only(val ids: Set<RestaurantId>) : RestaurantScope {
        override fun allows(restaurantId: RestaurantId): Boolean = restaurantId in ids
    }
}

/** Пользователь запроса: роль из JWT, рестораны наблюдателя — из БД (кэш 30 с, [usecase.ResolvePrincipal]). */
data class Principal(
    val userId: String,
    val login: String,
    val role: Role,
    val restaurantIds: Set<RestaurantId> = emptySet(),
) {
    val scope: RestaurantScope
        get() = if (role == Role.OBSERVER) RestaurantScope.Only(restaurantIds) else RestaurantScope.All

    val permissions: Set<Permission> get() = AccessPolicy.permissions(role)

    fun can(permission: Permission): Boolean = AccessPolicy.allows(role, permission)
}

/** Рестораны наблюдателей (`user_restaurants`). Только в транзакции. */
interface UserRestaurantRepository {
    suspend fun restaurantsOf(userId: String): Set<RestaurantId>

    suspend fun replace(userId: String, restaurantIds: Set<RestaurantId>)
}
