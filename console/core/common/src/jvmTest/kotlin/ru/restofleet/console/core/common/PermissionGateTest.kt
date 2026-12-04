package ru.restofleet.console.core.common

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PermissionGateTest {
    private data class Row(
        val name: String,
        val permissions: Set<String>,
        val read: String?,
        val write: String?,
        val expected: Access,
    )

    @Test
    fun `access table`() {
        val rows = listOf(
            Row("no read right hides", emptySet(), "profile.read", "profile.write", Access.Hidden),
            Row("write without read still hides", setOf("profile.write"), "profile.read", "profile.write", Access.Hidden),
            Row("read only", setOf("profile.read"), "profile.read", "profile.write", Access.ReadOnly),
            Row("read and write", setOf("profile.read", "profile.write"), "profile.read", "profile.write", Access.Enabled),
            Row("no requirement is always enabled", emptySet(), null, null, Access.Enabled),
            Row("write defaults to read", setOf("a"), "a", "a", Access.Enabled),
            Row("dangerous command: send without dangerous is read only", setOf("command.send"), "command.send", "command.send_dangerous", Access.ReadOnly),
            Row("dangerous command: admin", setOf("command.send", "command.send_dangerous"), "command.send", "command.send_dangerous", Access.Enabled),
            Row("only write requirement", setOf("x"), null, "x", Access.Enabled),
            Row("only write requirement missing", emptySet(), null, "x", Access.ReadOnly),
        )
        rows.forEach { r ->
            assertThat(PermissionGate(r.permissions).access(r.read, r.write)).isEqualTo(r.expected)
        }
    }

    @Test
    fun `has and visible helpers`() {
        val gate = PermissionGate(setOf("a", "b"))
        assertThat(gate.has("a")).isTrue()
        assertThat(gate.has("c")).isFalse()
        assertThat(gate.hasAny("c", "b")).isTrue()
        assertThat(gate.hasAny("c", "d")).isFalse()
        assertThat(gate.canSee("a")).isTrue()
        assertThat(gate.canSee("c")).isFalse()
        assertThat(PermissionGate.NONE.has("a")).isFalse()
    }

    @Test
    fun `holder publishes the gate and clears it`() = runTest {
        val holder = UserPermissions()
        assertThat(ObservePermissions(holder)().first()).isEqualTo(PermissionGate.NONE)

        holder.set(listOf("x", "y"))
        assertThat(ObservePermissions(holder)().first().has("y")).isTrue()
        assertThat(holder.current.value.permissions).containsExactly("x", "y")

        holder.clear()
        assertThat(holder.current.value).isEqualTo(PermissionGate.NONE)
    }
}

class RightsTest {
    @Test
    fun `rights mirror the contract codes one to one`() {
        val mirrored = Rights::class.java.declaredFields.filter { it.type == String::class.java }
            .map { it.apply { isAccessible = true }.get(null) as String }
        assertThat(mirrored).containsExactlyElementsIn(ru.restofleet.shared.protocol.rest.console.PermissionCodes.ALL)
    }
}
