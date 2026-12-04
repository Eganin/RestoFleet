package ru.restofleet.console.root

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.ExperimentalDecomposeApi
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import ru.restofleet.console.core.common.PermissionGate
import ru.restofleet.console.core.decompose.ContentComponent
import ru.restofleet.console.core.testing.DecomposeTestSupport
import ru.restofleet.shared.protocol.rest.console.PermissionCodes

@OptIn(ExperimentalDecomposeApi::class)
class DesktopMainComponentTest {
    init {
        DecomposeTestSupport.disableMainThreadCheck()
    }

    private class Marker(val screen: Screen) : ContentComponent {
        @androidx.compose.runtime.Composable
        override fun Content() = Unit
    }

    private class Recorder : ScreenFactory {
        val created = mutableListOf<Screen>()
        var navigator: MainNavigator? = null
        override fun create(context: ComponentContext, screen: Screen, navigator: MainNavigator): ContentComponent {
            created += screen
            this.navigator = navigator
            return Marker(screen)
        }
    }

    private val admin = PermissionGate(PermissionCodes.ALL.toSet())
    private val observer = PermissionGate(
        PermissionCodes.ALL.toSet() - setOf(
            PermissionCodes.PROFILE_READ, PermissionCodes.RULE_READ, PermissionCodes.AUDIT_READ,
        ),
    )

    private class Env(gate: PermissionGate, width: Int = 1440) {
        val lifecycle = LifecycleRegistry().apply { resume() }
        val permissions = MutableStateFlow(gate)
        val screens = Recorder()
        var realtime = 0
        var loggedOut = 0
        val component = DesktopMainComponent(
            componentContext = DefaultComponentContext(lifecycle),
            screens = screens,
            permissions = permissions,
            onLogout = { loggedOut++ },
            uiContext = Dispatchers.Unconfined,
            startRealtime = { realtime++ },
            stopRealtime = { realtime-- },
            windowWidthDp = width,
        )
        val active get() = component.stack.value.active.instance
    }

    @Test
    fun `admin sees all ten sections in the fixed order`() {
        val env = Env(admin)

        assertThat(env.component.sections.value.map { it.title }).containsExactly(
            "Обзор", "Инциденты", "Доступность", "Рестораны", "Устройства", "Тревоги", "Профили", "Правила", "Отчёты",
            "Аудит",
        ).inOrder()
    }

    @Test
    fun `observer does not see profiles, rules and audit`() {
        val env = Env(observer)

        val titles = env.component.sections.value.map { it.title }

        assertThat(titles).containsNoneOf("Профили", "Правила", "Аудит")
        assertThat(titles).hasSize(7)
    }

    @Test
    fun `hidden section cannot be selected`() {
        val env = Env(observer)

        env.component.select(Section.Audit)

        assertThat(env.component.activeSection).isEqualTo(Section.Overview)
    }

    @Test
    fun `sections are created lazily on first visit`() {
        val env = Env(admin)
        assertThat(env.screens.created).containsExactly(Screen.Dashboard)

        env.component.select(Section.Restaurants)

        assertThat(env.screens.created).containsExactly(Screen.Dashboard, Screen.Restaurants).inOrder()
    }

    @Test
    fun `switching sections keeps the stack and its open card`() {
        val env = Env(admin)
        env.component.select(Section.Alerts)
        env.component.open(Screen.DeviceDetails("d1"))

        env.component.select(Section.Overview)
        env.component.select(Section.Alerts)

        assertThat(env.active.panels.value.details!!.configuration).isEqualTo(Screen.DeviceDetails("d1"))
        assertThat(env.screens.created.count { it == Screen.DeviceDetails("d1") }).isEqualTo(1)
        assertThat(env.screens.created.count { it == Screen.AlertList }).isEqualTo(1)
    }

    @Test
    fun `opening a card puts it next to the list, a second card replaces the first`() {
        val env = Env(admin)
        env.component.open(Screen.DeviceDetails("d1"))
        env.component.open(Screen.IncidentDetails("i1"))

        val panels = env.active.panels.value
        assertThat(panels.main.configuration).isEqualTo(Screen.Dashboard)
        assertThat(panels.details!!.configuration).isEqualTo(Screen.IncidentDetails("i1"))
    }

    @Test
    fun `back closes the card and then has nothing to close`() {
        val env = Env(admin)
        env.component.open(Screen.DeviceDetails("d1"))

        env.screens.navigator!!.back()
        assertThat(env.active.hasDetails).isFalse()
        assertThat(env.component.closeDetails()).isFalse()
    }

    @Test
    fun `device list with a restaurant filter replaces the list of the devices section`() {
        val env = Env(admin)
        env.component.open(Screen.DeviceDetails("d1"))

        env.component.open(Screen.Devices("r1", "Сокол", problemsOnly = false))

        assertThat(env.component.activeSection).isEqualTo(Section.Devices)
        assertThat(env.active.panels.value.main.configuration).isEqualTo(Screen.Devices("r1", "Сокол", false))
        assertThat(env.active.hasDetails).isFalse()
    }

    @Test
    fun `narrow window shows one panel, wide shows two, new sections follow the current mode`() {
        val env = Env(admin, width = 1440)
        assertThat(env.active.panels.value.mode).isEqualTo(com.arkivanov.decompose.router.panels.ChildPanelsMode.DUAL)

        env.component.onWindowWidth(DesktopMainComponent.DUAL_THRESHOLD_DP - 1)
        assertThat(env.active.panels.value.mode).isEqualTo(com.arkivanov.decompose.router.panels.ChildPanelsMode.SINGLE)

        env.component.select(Section.Restaurants)
        assertThat(env.active.panels.value.mode).isEqualTo(com.arkivanov.decompose.router.panels.ChildPanelsMode.SINGLE)

        env.component.onWindowWidth(DesktopMainComponent.DUAL_THRESHOLD_DP)
        assertThat(env.active.panels.value.mode).isEqualTo(com.arkivanov.decompose.router.panels.ChildPanelsMode.DUAL)
        env.component.select(Section.Overview)
        assertThat(env.active.panels.value.mode).isEqualTo(com.arkivanov.decompose.router.panels.ChildPanelsMode.DUAL)
    }

    @Test
    fun `window that starts narrow creates single-panel sections`() {
        val env = Env(admin, width = 900)
        assertThat(env.active.panels.value.mode).isEqualTo(com.arkivanov.decompose.router.panels.ChildPanelsMode.SINGLE)
    }

    @Test
    fun `switchTab from a screen maps the android tab to a section`() {
        val env = Env(admin)

        env.screens.navigator!!.switchTab(Tab.Alerts)

        assertThat(env.component.activeSection).isEqualTo(Section.Alerts)
    }

    @Test
    fun `losing the right to the active section moves to the first visible one`() {
        val env = Env(admin)
        env.component.select(Section.Rules)

        env.permissions.value = observer

        assertThat(env.component.activeSection).isEqualTo(Section.Overview)
        assertThat(env.component.sections.value).doesNotContain(Section.Rules)
    }

    @Test
    fun `without rights nothing is shown`() {
        val env = Env(PermissionGate.NONE)
        assertThat(env.component.sections.value).isEmpty()
    }

    @Test
    fun `logout is forwarded and realtime lives with the screen`() {
        val env = Env(admin)
        assertThat(env.realtime).isEqualTo(1)

        env.screens.navigator!!.logout()
        env.lifecycle.destroy()

        assertThat(env.loggedOut).isEqualTo(1)
        assertThat(env.realtime).isEqualTo(0)
    }

    @Test
    fun `every section has a distinct root screen and the android tabs map onto sections`() {
        assertThat(Section.entries.map { it.root }.toSet()).hasSize(Section.entries.size)
        assertThat(Tab.entries.map { it.toSection() }).containsExactly(
            Section.Overview, Section.Devices, Section.Alerts, Section.Restaurants,
        ).inOrder()
    }
}
