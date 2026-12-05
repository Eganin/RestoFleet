package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.capability.AgentMode
import ru.restofleet.agent.domain.capability.AgentMode.DEVICE_OWNER
import ru.restofleet.agent.domain.capability.AgentMode.NORMAL
import ru.restofleet.agent.domain.capability.Capabilities
import ru.restofleet.agent.domain.capability.LaunchStrategy
import ru.restofleet.agent.domain.capability.Permission
import ru.restofleet.agent.domain.command.Command
import ru.restofleet.agent.domain.command.CommandOutcome
import ru.restofleet.agent.domain.command.Level
import ru.restofleet.agent.domain.fake.FakeAppLauncher
import ru.restofleet.agent.domain.fake.FakeBeeper
import ru.restofleet.agent.domain.fake.FakeDeviceAdmin
import ru.restofleet.agent.domain.fake.FakeUserNotifier
import ru.restofleet.agent.domain.port.CapabilitiesSource
import ru.restofleet.agent.domain.usecase.DeviceOwnerCommandsTest.Kiosk.IN_ALLOWLIST
import ru.restofleet.agent.domain.usecase.DeviceOwnerCommandsTest.Kiosk.NONE
import ru.restofleet.agent.domain.usecase.DeviceOwnerCommandsTest.Kiosk.OUT_OF_ALLOWLIST
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome

/**
 * Табличный тест DO-команд (ДМ10.1, S9): команда × режим (обычный / Device Owner) × киоск (нет / пакет команды в
 * allowlist / вне его) → итог и вызов порта. Строки S9: `reboot` в обычном режиме → `unsupported`/
 * `requires_device_owner` без обращения к порту; в DO — перезагрузка.
 */
class DeviceOwnerCommandsTest {

    enum class Kiosk { NONE, IN_ALLOWLIST, OUT_OF_ALLOWLIST }

    private data class Row(
        val command: Command,
        val mode: AgentMode,
        val kiosk: Kiosk,
        val outcome: CommandOutcome,
        val call: String?,
    )

    private val sha = "a".repeat(64)
    private val waiter = "ru.restofleet.dummy.waiter"

    private val ping = Command.Ping
    private val message = Command.ShowMessage("Проверьте планшет", Level.WARNING)
    private val launch = Command.LaunchApp(waiter, null)
    private val beep = Command.Beep(1_000)
    private val reboot = Command.Reboot
    private val install = Command.InstallApk(waiter, "https://apk-host/w.apk", sha)
    private val lock = Command.LockTask(waiter, "https://kitchen/s")
    private val unlock = Command.UnlockTask

    private val ok = CommandOutcome.Succeeded()
    private val pong = CommandOutcome.Succeeded(mapOf("deviceTime" to "42"))
    private val needsDo = CommandOutcome.Unsupported("requires_device_owner")
    private val kioskActive = CommandOutcome.Failed("kiosk_active")

    private val rows = listOf(
        Row(ping, NORMAL, NONE, pong, null),
        Row(ping, NORMAL, IN_ALLOWLIST, pong, null),
        Row(ping, NORMAL, OUT_OF_ALLOWLIST, pong, null),
        Row(ping, DEVICE_OWNER, NONE, pong, null),
        Row(ping, DEVICE_OWNER, IN_ALLOWLIST, pong, null),
        Row(ping, DEVICE_OWNER, OUT_OF_ALLOWLIST, pong, null),

        Row(message, NORMAL, NONE, ok, "notify:WARNING"),
        Row(message, NORMAL, IN_ALLOWLIST, kioskActive, null),
        Row(message, NORMAL, OUT_OF_ALLOWLIST, kioskActive, null),
        Row(message, DEVICE_OWNER, NONE, ok, "notify:WARNING"),
        Row(message, DEVICE_OWNER, IN_ALLOWLIST, kioskActive, null),
        Row(message, DEVICE_OWNER, OUT_OF_ALLOWLIST, kioskActive, null),

        Row(launch, NORMAL, NONE, ok, "launch:$waiter:VIA_NOTIFICATION"),
        Row(launch, NORMAL, IN_ALLOWLIST, ok, "launch:$waiter:VIA_NOTIFICATION"),
        Row(launch, NORMAL, OUT_OF_ALLOWLIST, kioskActive, null),
        Row(launch, DEVICE_OWNER, NONE, ok, "launch:$waiter:DIRECT_DO"),
        Row(launch, DEVICE_OWNER, IN_ALLOWLIST, ok, "launch:$waiter:DIRECT_DO"),
        Row(launch, DEVICE_OWNER, OUT_OF_ALLOWLIST, kioskActive, null),

        Row(beep, NORMAL, NONE, ok, "beep:1000"),
        Row(beep, NORMAL, IN_ALLOWLIST, ok, "beep:1000"),
        Row(beep, NORMAL, OUT_OF_ALLOWLIST, ok, "beep:1000"),
        Row(beep, DEVICE_OWNER, NONE, ok, "beep:1000"),
        Row(beep, DEVICE_OWNER, IN_ALLOWLIST, ok, "beep:1000"),
        Row(beep, DEVICE_OWNER, OUT_OF_ALLOWLIST, ok, "beep:1000"),

        // S9
        Row(reboot, NORMAL, NONE, needsDo, null),
        Row(reboot, NORMAL, IN_ALLOWLIST, needsDo, null),
        Row(reboot, NORMAL, OUT_OF_ALLOWLIST, needsDo, null),
        Row(reboot, DEVICE_OWNER, NONE, ok, "reboot"),
        Row(reboot, DEVICE_OWNER, IN_ALLOWLIST, ok, "reboot"),
        Row(reboot, DEVICE_OWNER, OUT_OF_ALLOWLIST, ok, "reboot"),

        Row(install, NORMAL, NONE, needsDo, null),
        Row(install, NORMAL, IN_ALLOWLIST, needsDo, null),
        Row(install, NORMAL, OUT_OF_ALLOWLIST, needsDo, null),
        Row(install, DEVICE_OWNER, NONE, ok, "install:$waiter:https://apk-host/w.apk:$sha"),
        Row(install, DEVICE_OWNER, IN_ALLOWLIST, ok, "install:$waiter:https://apk-host/w.apk:$sha"),
        Row(install, DEVICE_OWNER, OUT_OF_ALLOWLIST, ok, "install:$waiter:https://apk-host/w.apk:$sha"),

        Row(lock, NORMAL, NONE, needsDo, null),
        Row(lock, NORMAL, IN_ALLOWLIST, needsDo, null),
        Row(lock, NORMAL, OUT_OF_ALLOWLIST, needsDo, null),
        Row(lock, DEVICE_OWNER, NONE, ok, "lock:$waiter:https://kitchen/s"),
        Row(lock, DEVICE_OWNER, IN_ALLOWLIST, ok, "lock:$waiter:https://kitchen/s"),
        Row(lock, DEVICE_OWNER, OUT_OF_ALLOWLIST, ok, "lock:$waiter:https://kitchen/s"),

        Row(unlock, NORMAL, NONE, needsDo, null),
        Row(unlock, NORMAL, IN_ALLOWLIST, needsDo, null),
        Row(unlock, NORMAL, OUT_OF_ALLOWLIST, needsDo, null),
        Row(unlock, DEVICE_OWNER, NONE, ok, "unlock"),
        Row(unlock, DEVICE_OWNER, IN_ALLOWLIST, ok, "unlock"),
        Row(unlock, DEVICE_OWNER, OUT_OF_ALLOWLIST, ok, "unlock"),
    )

    @Test
    fun everyCommandModeAndKioskStateGivesTheTabledOutcome() = runTest {
        rows.forEach { row ->
            val admin = FakeDeviceAdmin()
            val notifier = FakeUserNotifier()
            val launcher = FakeAppLauncher()
            val beeper = FakeBeeper().apply { result = { Outcome.Success(emptyMap()) } }
            val caps = Capabilities(
                mode = row.mode,
                apiLevel = 36,
                granted = setOf(Permission.POST_NOTIFICATIONS),
                kioskActive = row.kiosk != NONE,
                kioskPackages = when (row.kiosk) {
                    NONE -> emptySet()
                    IN_ALLOWLIST -> setOf("ru.restofleet.agent", waiter)
                    OUT_OF_ALLOWLIST -> setOf("ru.restofleet.agent", "com.android.chrome")
                },
            )
            val execute = ExecuteCommand(CapabilitiesSource { caps }, admin, notifier, launcher, beeper, Clock { 42L })

            val outcome = execute(row.command)

            val calls = admin.calls +
                notifier.calls.map { "notify:${it.second}" } +
                launcher.calls.map { "launch:${it.pkg}:${it.strategy}" } +
                beeper.calls.map { "beep:$it" }
            val label = "${row.command} / ${row.mode} / ${row.kiosk}"
            assertWithMessage(label).that(outcome).isEqualTo(row.outcome)
            assertWithMessage("$label: calls").that(calls).isEqualTo(listOfNotNull(row.call))
        }
    }

    @Test
    fun tableCoversEveryCommandInEveryModeAndKioskState() {
        val commands = listOf(ping, message, launch, beep, reboot, install, lock, unlock)
        val combinations = rows.map { Triple(it.command, it.mode, it.kiosk) }.toSet()

        assertWithMessage("rows").that(rows).hasSize(commands.size * AgentMode.entries.size * Kiosk.entries.size)
        assertWithMessage("combinations").that(combinations).hasSize(rows.size)
        assertWithMessage("strategies").that(LaunchStrategy.entries).contains(LaunchStrategy.DIRECT_DO)
    }
}
