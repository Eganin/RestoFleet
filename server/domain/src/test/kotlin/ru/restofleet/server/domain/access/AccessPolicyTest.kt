package ru.restofleet.server.domain.access

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import ru.restofleet.server.domain.access.Permission.ALERT_MANAGE
import ru.restofleet.server.domain.access.Permission.ALERT_READ
import ru.restofleet.server.domain.access.Permission.AUDIT_READ
import ru.restofleet.server.domain.access.Permission.AVAILABILITY_READ
import ru.restofleet.server.domain.access.Permission.COMMAND_GROUP
import ru.restofleet.server.domain.access.Permission.COMMAND_SEND
import ru.restofleet.server.domain.access.Permission.COMMAND_SEND_DANGEROUS
import ru.restofleet.server.domain.access.Permission.DEVICE_DECOMMISSION
import ru.restofleet.server.domain.access.Permission.DEVICE_READ
import ru.restofleet.server.domain.access.Permission.INCIDENT_MANAGE
import ru.restofleet.server.domain.access.Permission.INCIDENT_READ
import ru.restofleet.server.domain.access.Permission.PROFILE_READ
import ru.restofleet.server.domain.access.Permission.PROFILE_WRITE
import ru.restofleet.server.domain.access.Permission.PROFILE_WRITE_GLOBAL
import ru.restofleet.server.domain.access.Permission.PROVISIONING_ISSUE
import ru.restofleet.server.domain.access.Permission.REPORT_READ
import ru.restofleet.server.domain.access.Permission.RESTAURANT_READ
import ru.restofleet.server.domain.access.Permission.RESTAURANT_WRITE
import ru.restofleet.server.domain.access.Permission.RULE_READ
import ru.restofleet.server.domain.access.Permission.RULE_WRITE
import ru.restofleet.server.domain.access.Permission.SHADOW_WRITE
import ru.restofleet.server.domain.access.Permission.SUMMARY_READ
import ru.restofleet.server.domain.restaurant.RestaurantId

/** Таблица «роль × право» (реш. 612): каждая клетка — явная строка. */
class AccessPolicyTest {

    private data class Row(val permission: Permission, val admin: Boolean, val support: Boolean, val observer: Boolean)

    private val table = listOf(
        Row(DEVICE_READ, admin = true, support = true, observer = true),
        Row(DEVICE_DECOMMISSION, admin = true, support = false, observer = false),
        Row(SHADOW_WRITE, admin = true, support = true, observer = false),
        Row(COMMAND_SEND, admin = true, support = true, observer = false),
        Row(COMMAND_SEND_DANGEROUS, admin = true, support = false, observer = false),
        Row(COMMAND_GROUP, admin = true, support = true, observer = false),
        Row(ALERT_READ, admin = true, support = true, observer = true),
        Row(ALERT_MANAGE, admin = true, support = true, observer = false),
        Row(INCIDENT_READ, admin = true, support = true, observer = true),
        Row(INCIDENT_MANAGE, admin = true, support = true, observer = false),
        Row(SUMMARY_READ, admin = true, support = true, observer = true),
        Row(RESTAURANT_READ, admin = true, support = true, observer = true),
        Row(RESTAURANT_WRITE, admin = true, support = true, observer = false),
        Row(PROVISIONING_ISSUE, admin = true, support = true, observer = false),
        Row(PROFILE_READ, admin = true, support = true, observer = false),
        Row(PROFILE_WRITE, admin = true, support = true, observer = false),
        Row(PROFILE_WRITE_GLOBAL, admin = true, support = false, observer = false),
        Row(RULE_READ, admin = true, support = true, observer = false),
        Row(RULE_WRITE, admin = true, support = false, observer = false),
        Row(AVAILABILITY_READ, admin = true, support = true, observer = true),
        Row(REPORT_READ, admin = true, support = true, observer = true),
        Row(AUDIT_READ, admin = true, support = true, observer = false),
    )

    @Test
    fun everyRoleTimesEveryPermission() {
        assertThat(table.map { it.permission }).containsExactlyElementsIn(Permission.entries)
        table.forEach { row ->
            assertWithMessage("admin ${row.permission}").that(AccessPolicy.allows(Role.ADMIN, row.permission))
                .isEqualTo(row.admin)
            assertWithMessage("support ${row.permission}").that(AccessPolicy.allows(Role.SUPPORT, row.permission))
                .isEqualTo(row.support)
            assertWithMessage("observer ${row.permission}").that(AccessPolicy.allows(Role.OBSERVER, row.permission))
                .isEqualTo(row.observer)
        }
    }

    @Test
    fun rolesAndCodes() {
        assertThat(Role.entries.map { it.code }).containsExactly("admin", "support", "observer").inOrder()
        assertThat(Role.fromCode("observer")).isEqualTo(Role.OBSERVER)
        assertThat(Role.fromCode("root")).isNull()
        assertThat(Role.fromCode(null)).isNull()
        assertThat(Permission.entries.map { it.code }).containsNoDuplicates()
    }

    @Test
    fun principalScopeDependsOnRole() {
        val ids = setOf(RestaurantId("r-1"))
        val observer = Principal("u", "o", Role.OBSERVER, ids)
        assertThat(observer.scope).isEqualTo(RestaurantScope.Only(ids))
        assertThat(observer.scope.allows(RestaurantId("r-1"))).isTrue()
        assertThat(observer.scope.allows(RestaurantId("r-2"))).isFalse()
        assertThat(observer.can(DEVICE_READ)).isTrue()
        assertThat(observer.can(SHADOW_WRITE)).isFalse()
        val support = Principal("u", "s", Role.SUPPORT, ids)
        assertThat(support.scope).isEqualTo(RestaurantScope.All)
        assertThat(RestaurantScope.All.allows(RestaurantId("any"))).isTrue()
        assertThat(support.permissions).doesNotContain(COMMAND_SEND_DANGEROUS)
    }
}
