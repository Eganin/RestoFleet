package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.capability.AgentMode
import ru.restofleet.agent.domain.capability.Capabilities
import ru.restofleet.agent.domain.fake.FakeDeviceAdmin
import ru.restofleet.agent.domain.fake.FakeBrokerSession
import ru.restofleet.agent.domain.fake.FakeMessagePublisher
import ru.restofleet.agent.domain.fake.FakeOutbox
import ru.restofleet.agent.domain.fake.FakePayloadEncoder
import ru.restofleet.agent.domain.fake.FakeShadowStore
import ru.restofleet.agent.domain.fake.TestError
import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.model.KioskSpec
import ru.restofleet.agent.domain.port.CapabilitiesSource
import ru.restofleet.agent.domain.port.LocalMoment
import ru.restofleet.agent.domain.port.LocalTimeSource
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.WeekDay
import ru.restofleet.shared.shadow.WorkInterval
import ru.restofleet.shared.shadow.WorkSchedule

/** Применение политик устройства из `desired` (AG-52, ДМ10.3): allowlist, киоск, пояс. */
class ApplyDevicePolicyTest {
    private var caps = Capabilities(AgentMode.DEVICE_OWNER, 36, emptySet())
    private val admin = FakeDeviceAdmin()
    private var zoneKnown = true
    private val policy = ApplyDevicePolicy(
        CapabilitiesSource { caps },
        admin,
        LocalTimeSource { if (zoneKnown) LocalMoment(WeekDay.MON, 0) else null },
    )
    private val chrome = "com.android.chrome"
    private val kiosk = KioskSpec(true, chrome, "https://kitchen.example/s")

    private fun shadow(
        kiosk: KioskSpec? = null,
        allowedApps: List<String>? = null,
        timezone: String? = null,
    ) = DesiredShadow(1, 30, emptyList(), emptyList(), kiosk = kiosk, allowedApps = allowedApps, timezone = timezone)

    private fun normal() {
        caps = Capabilities(AgentMode.NORMAL, 36, emptySet())
    }

    @Test
    fun withoutPolicyFieldsNothingHappens() = runTest {
        assertThat(policy(shadow())).isEmpty()
        assertThat(admin.calls).isEmpty()
    }

    @Test
    fun deviceOwnerEntersKioskAfterSettingAllowlistWithKioskPackage() = runTest {
        assertThat(policy(shadow(kiosk, allowedApps = listOf("ru.restofleet.dummy.waiter")))).isEmpty()

        assertThat(admin.calls).containsExactly(
            "allow:ru.restofleet.dummy.waiter,$chrome",
            "lock:$chrome:https://kitchen.example/s",
        ).inOrder()
    }

    @Test
    fun activeLockTaskKeepsCurrentAllowlistPackagesUntilExit() = runTest {
        // RV-10 (ДМ18, реш. 778): `lock_task B` вне `desired.kiosk` не снимается повтором `desired` (retained,
        // перезапуск сервиса); сужение списка — после выхода из lock task. Таблица: lock task × текущий список → итог.
        data class Row(val lockTask: Boolean, val current: List<String>, val kiosk: KioskSpec?, val expected: String)
        val waiter = "ru.restofleet.dummy.waiter"
        val pos = "com.example.pos"
        listOf(
            Row(true, listOf("ru.restofleet.agent", waiter, pos), null, "allow:$waiter,ru.restofleet.agent,$pos"),
            Row(true, listOf(waiter), null, "allow:$waiter"),
            Row(true, listOf(pos), kiosk, "allow:$waiter,$chrome,$pos"),
            Row(false, listOf(waiter, pos), null, "allow:$waiter"),
            Row(false, listOf(pos), kiosk, "allow:$waiter,$chrome"),
        ).forEach { row ->
            admin.calls.clear()
            admin.currentAllowlist = row.current
            caps = caps.copy(kioskActive = row.lockTask)

            policy(shadow(row.kiosk, allowedApps = listOf(waiter)))

            assertThat(admin.calls.first()).isEqualTo(row.expected)
        }
    }

    @Test
    fun kioskInLockTaskIsNotEnteredAgain() = runTest {
        caps = caps.copy(kioskActive = true)

        assertThat(policy(shadow(kiosk))).isEmpty()
        assertThat(admin.calls).isEmpty()
    }

    @Test
    fun disabledKioskExitsLockTask() = runTest {
        caps = caps.copy(kioskActive = true)

        assertThat(policy(shadow(kiosk.copy(enabled = false)))).isEmpty()
        assertThat(admin.calls).containsExactly("unlock")
    }

    @Test
    fun normalModeReportsRequiresDeviceOwnerWithoutPortCalls() = runTest {
        normal()

        assertThat(policy(shadow(kiosk, allowedApps = listOf(chrome))))
            .containsExactly("allowedApps:requires_device_owner", "kiosk:requires_device_owner").inOrder()
        assertThat(admin.calls).isEmpty()
    }

    @Test
    fun portFailuresBecomeErrorsWithTheirField() = runTest {
        admin.allowlistResult = { Outcome.Failure(TestError("not_device_owner")) }
        admin.lockResult = { Outcome.Failure(TestError("lock_task_not_permitted")) }

        assertThat(policy(shadow(kiosk, allowedApps = emptyList())))
            .containsExactly("allowedApps:not_device_owner", "kiosk:lock_task_not_permitted").inOrder()
    }

    @Test
    fun exitFailureIsReported() = runTest {
        caps = caps.copy(kioskActive = true)
        admin.unlockResult = { Outcome.Failure(TestError("not_device_owner")) }

        assertThat(policy(shadow(kiosk.copy(enabled = false)))).containsExactly("kiosk:not_device_owner")
    }

    @Test
    fun invalidKioskArgumentsAreReported() = runTest {
        assertThat(policy(shadow(kiosk.copy(pkg = "nope")))).containsExactly("kiosk:invalid_package")
        assertThat(admin.calls).isEmpty()
    }

    @Test
    fun unknownTimezoneIsReported() = runTest {
        zoneKnown = false

        assertThat(policy(shadow(timezone = "Mars/Olympus"))).containsExactly("timezone:unknown")
        assertThat(policy(shadow(timezone = null))).isEmpty()
    }

    @Test
    fun brokenCapabilitiesSourceBecomesAnErrorNotACrash() = runTest {
        val broken = ApplyDevicePolicy(CapabilitiesSource { error("boom") }, admin, LocalTimeSource { null })

        assertThat(broken(shadow(kiosk))).containsExactly("device_policy:exception:IllegalStateException")
    }
}

/** `ApplyDesiredShadow` с политиками устройства (AG-52): эхо полей, ошибки, повтор той же версии, восстановление. */
class ApplyDesiredShadowDevicePolicyTest {
    private val store = FakeShadowStore()
    private val publisher = FakeMessagePublisher()
    private val admin = FakeDeviceAdmin()
    private var caps = Capabilities(AgentMode.DEVICE_OWNER, 36, emptySet())
    private val apply = ApplyDesiredShadow(
        store,
        PublishOrBuffer(FakeBrokerSession(), publisher, FakeOutbox()),
        FakePayloadEncoder(),
        Clock { 9_000L },
        ApplyDevicePolicy(CapabilitiesSource { caps }, admin, LocalTimeSource { LocalMoment(WeekDay.MON, 0) }),
    )
    private val kiosk = KioskSpec(true, "com.android.chrome", null)

    private fun report() = String(publisher.published.last().payload)

    @Test
    fun newerVersionAppliesPolicyAndReportsItsErrors() = runTest {
        caps = Capabilities(AgentMode.NORMAL, 36, emptySet())

        apply(DesiredShadow(1, 30, emptyList(), emptyList(), kiosk = kiosk))

        assertThat(store.saved.single().kiosk).isEqualTo(kiosk)
        assertThat(report()).contains("e[kiosk:requires_device_owner]")
    }

    @Test
    fun sameVersionReappliesPolicySoKioskIsRestoredAfterReboot() = runTest {
        store.version = 4

        apply(DesiredShadow(4, 30, emptyList(), emptyList(), kiosk = kiosk))

        assertThat(store.saved).isEmpty()
        assertThat(admin.calls).containsExactly("lock:com.android.chrome:null")
    }

    @Test
    fun olderVersionDoesNotTouchTheDevice() = runTest {
        store.version = 4

        apply(DesiredShadow(3, 30, emptyList(), emptyList(), kiosk = kiosk))

        assertThat(admin.calls).isEmpty()
    }

    @Test
    fun invalidAllowedAppsAndWorkHoursAreDroppedAndReported() = runTest {
        val hours = WorkSchedule(mapOf("mon" to listOf(WorkInterval("10:00", "10:00"))))

        apply(
            DesiredShadow(
                1, 30, emptyList(), emptyList(),
                workHours = hours,
                allowedApps = listOf("com.android.chrome", "bad", " ", "com.android.chrome"),
            ),
        )

        assertThat(store.saved.single().allowedApps).containsExactly("com.android.chrome")
        assertThat(store.saved.single().workHours).isEqualTo(hours)
        assertThat(report()).contains(
            "e[allowedApps:invalid_name:bad, allowedApps:empty, workHours:mon[0]:empty_interval]",
        )
        assertThat(admin.calls).containsExactly("allow:com.android.chrome")
    }

    private val reapply = ReapplyDevicePolicy(
        store,
        ApplyDevicePolicy(CapabilitiesSource { caps }, admin, LocalTimeSource { LocalMoment(WeekDay.MON, 0) }),
    )

    @Test
    fun reapplyRunsPolicyOnTheSavedShadowWithoutReporting() = runTest {
        store.save(DesiredShadow(7, 30, emptyList(), emptyList(), kiosk = kiosk))

        assertThat(reapply()).isEmpty()

        assertThat(admin.calls).containsExactly("lock:com.android.chrome:null")
        assertThat(publisher.published).isEmpty()
    }

    @Test
    fun reapplyWithoutStoredShadowDoesNothing() = runTest {
        assertThat(reapply()).isEmpty()
        assertThat(admin.calls).isEmpty()
    }
}
