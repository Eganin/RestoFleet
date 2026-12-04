package ru.restofleet.agent.domain.usecase

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import ru.restofleet.agent.domain.capability.AgentMode
import ru.restofleet.agent.domain.capability.Capabilities
import ru.restofleet.agent.domain.fake.FakeCheckResultJournal
import ru.restofleet.agent.domain.fake.FakeDeviceAdmin
import ru.restofleet.agent.domain.fake.FakeShadowStore
import ru.restofleet.agent.domain.model.DesiredShadow
import ru.restofleet.agent.domain.model.KioskSpec
import ru.restofleet.agent.domain.port.CapabilitiesSource
import ru.restofleet.agent.domain.port.LocalTimeSource
import ru.restofleet.shared.kernel.Clock

/** ДМ10.2: режим Device Owner пересчитывается при старте и по смене владельца; самовыдача — один раз на переход. */
class RefreshDeviceOwnerModeTest {
    private var mode = AgentMode.NORMAL
    private var broken = false
    private val caps = CapabilitiesSource {
        check(!broken) { "dpm" }
        Capabilities(mode, 36, emptySet())
    }
    private val admin = FakeDeviceAdmin()
    private val store = FakeShadowStore()
    private val reapply = ReapplyDevicePolicy(store, ApplyDevicePolicy(caps, admin, LocalTimeSource { null }))
    private val refresh = RefreshDeviceOwnerMode(
        caps,
        GrantSelfPermissions(caps, admin, FakeCheckResultJournal(), Clock { 1L }),
        reapply,
    )

    @Test
    fun normalModeDoesNothing() = runTest {
        assertThat(refresh()).isEqualTo(AgentMode.NORMAL)
        assertThat(admin.grantCalls).isEqualTo(0)
    }

    @Test
    fun detectedDeviceOwnerGrantsOnceAndRestoresStoredKiosk() = runTest {
        store.save(DesiredShadow(3, 30, emptyList(), emptyList(), kiosk = KioskSpec(true, "com.android.chrome")))
        mode = AgentMode.DEVICE_OWNER

        assertThat(refresh()).isEqualTo(AgentMode.DEVICE_OWNER)
        assertThat(refresh()).isEqualTo(AgentMode.DEVICE_OWNER)

        assertThat(admin.grantCalls).isEqualTo(1)
        assertThat(admin.calls).containsExactly("lock:com.android.chrome:null")
    }

    @Test
    fun becomingDeviceOwnerLaterGrantsAgainAfterLosingTheRole() = runTest {
        refresh()
        mode = AgentMode.DEVICE_OWNER
        refresh()
        mode = AgentMode.NORMAL
        refresh()
        mode = AgentMode.DEVICE_OWNER
        refresh()

        assertThat(admin.grantCalls).isEqualTo(2)
    }

    @Test
    fun brokenSourceGivesNullAndKeepsTheLastMode() = runTest {
        mode = AgentMode.DEVICE_OWNER
        refresh()
        broken = true

        assertThat(refresh()).isNull()
        broken = false
        refresh()
        assertThat(admin.grantCalls).isEqualTo(1)
    }
}
