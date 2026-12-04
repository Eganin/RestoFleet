package ru.restofleet.console.root

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.router.stack.ChildStack
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.navigate
import com.arkivanov.decompose.router.stack.childStack
import com.arkivanov.decompose.value.MutableValue
import com.arkivanov.decompose.value.Value
import com.arkivanov.essenty.lifecycle.doOnDestroy
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ru.restofleet.console.core.common.PermissionGate
import ru.restofleet.console.core.decompose.componentScope
import kotlin.coroutines.CoroutineContext

/** Главный экран Desktop: общий предок для Android `MainComponent` и этого компонента — выбор по платформе в корне. */
sealed interface MainHost {
    /** Права текущего пользователя: корень кладёт их в composition (`LocalPermissions`). */
    val permissions: StateFlow<PermissionGate>
}

/**
 * Главный экран Desktop (реш. 623): боковая навигация из 10 секций, в каждой — список и карточка рядом.
 * Секции создаются при первом открытии и не уничтожаются при переключении (состояние списка сохраняется);
 * недоступные по правам секции не показываются и не создаются. Realtime живёт, пока жив экран.
 */
class DesktopMainComponent(
    componentContext: ComponentContext,
    private val screens: ScreenFactory,
    override val permissions: StateFlow<PermissionGate>,
    private val onLogout: () -> Unit,
    uiContext: CoroutineContext,
    startRealtime: () -> Unit = {},
    stopRealtime: () -> Unit = {},
    windowWidthDp: Int = DUAL_THRESHOLD_DP,
) : MainHost, ComponentContext by componentContext {
    private var dual = windowWidthDp >= DUAL_THRESHOLD_DP

    private val navigator = object : MainNavigator {
        override fun open(screen: Screen) = this@DesktopMainComponent.open(screen)

        override fun switchTab(tab: Tab) = select(tab.toSection())

        override fun back() {
            closeDetails()
        }

        override fun logout() = onLogout()

        override fun openRestaurant(restaurantId: String, name: String) = open(Screen.RestaurantCard(restaurantId, name))

        override val restaurantEditing: Boolean = true
    }

    private val navigation = StackNavigation<Section>()

    private val mutableSections = MutableValue(visible(permissions.value))

    /** Секции, доступные роли, в порядке боковой навигации. */
    val sections: Value<List<Section>> = mutableSections

    val stack: Value<ChildStack<Section, SectionComponent>> = childStack(
        source = navigation,
        serializer = null,
        initialConfiguration = mutableSections.value.firstOrNull() ?: Section.Overview,
        key = "desktop_sections",
        handleBackButton = false,
    ) { section, context -> SectionComponent(context, section, screens, navigator, dual) }

    val activeSection: Section get() = stack.value.active.configuration

    /** Открыта ли карточка в активной секции. */
    val hasDetails: Boolean get() = active().hasDetails

    private val scope = lifecycle.componentScope(uiContext)

    init {
        scope.launch {
            permissions.collect { gate ->
                val allowed = visible(gate)
                mutableSections.value = allowed
                if (activeSection !in allowed && allowed.isNotEmpty()) select(allowed.first())
            }
        }
        startRealtime()
        lifecycle.doOnDestroy(stopRealtime)
    }

    fun select(section: Section) {
        // Не `bringToFront`: он сравнивает классы, а все секции — один enum-класс, остальные секции были бы закрыты
        if (section in mutableSections.value) navigation.navigate { stack -> stack.filterNot { it == section } + section }
    }

    /** Окно изменило ширину: на `DUAL_THRESHOLD_DP` и шире — две панели, уже — одна. */
    fun onWindowWidth(widthDp: Int) {
        val wide = widthDp >= DUAL_THRESHOLD_DP
        if (wide == dual) return
        dual = wide
        stack.value.items.forEach { it.instance.setDual(wide) }
    }

    /** Открывает экран: список устройств заменяет список секции «Устройства», остальное — карточка рядом со списком. */
    fun open(screen: Screen) {
        val home = screen.listSection()
        if (home != null && home in mutableSections.value) {
            select(home)
            active().showMain(screen)
        } else {
            active().openDetails(screen)
        }
    }

    /** Закрывает карточку активной секции; `false` — закрывать было нечего. */
    fun closeDetails(): Boolean = active().closeDetails()

    private fun active(): SectionComponent = stack.value.active.instance

    private fun visible(gate: PermissionGate): List<Section> = Section.entries.filter { gate.canSee(it.read) }

    companion object {
        /** Порог ширины окна (dp) для режима «список и карточка рядом». */
        const val DUAL_THRESHOLD_DP = 1100
    }
}
