package ru.restofleet.console.root

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.ExperimentalDecomposeApi
import com.arkivanov.decompose.router.panels.ChildPanels
import com.arkivanov.decompose.router.panels.ChildPanelsMode
import com.arkivanov.decompose.router.panels.Panels
import com.arkivanov.decompose.router.panels.PanelsNavigation
import com.arkivanov.decompose.router.panels.activateDetails
import com.arkivanov.decompose.router.panels.childPanels
import com.arkivanov.decompose.router.panels.dismissDetails
import com.arkivanov.decompose.router.panels.navigate
import com.arkivanov.decompose.router.panels.setMode
import com.arkivanov.decompose.value.Value
import kotlinx.serialization.ExperimentalSerializationApi
import ru.restofleet.console.core.decompose.ContentComponent

/**
 * Секция Desktop: список (`main`) и карточка (`details`) рядом (реш. 623, 670). В узком окне показывается одна панель,
 * но обе остаются созданными: состояние списка не теряется при открытии карточки.
 */
@OptIn(ExperimentalDecomposeApi::class, ExperimentalSerializationApi::class)
class SectionComponent(
    componentContext: ComponentContext,
    val section: Section,
    screens: ScreenFactory,
    navigator: MainNavigator,
    dual: Boolean,
) : ComponentContext by componentContext {
    class Child(val screen: Screen, val component: ContentComponent)

    private val navigation = PanelsNavigation<Screen, Screen, Nothing>()

    val panels: Value<ChildPanels<Screen, Child, Screen, Child, Nothing, Nothing>> = childPanels(
        source = navigation,
        serializers = null,
        initialPanels = { Panels(main = section.root, mode = modeOf(dual)) },
        key = "panels_${section.name}",
        mainFactory = { screen, context -> Child(screen, screens.create(context, screen, navigator)) },
        detailsFactory = { screen, context -> Child(screen, screens.create(context, screen, navigator)) },
    )

    val hasDetails: Boolean get() = panels.value.details != null

    /** Открывает карточку рядом со списком; прежняя карточка заменяется. */
    fun openDetails(screen: Screen) = navigation.activateDetails(screen)

    /** Заменяет список секции (например, устройства выбранного ресторана); карточка закрывается. */
    fun showMain(screen: Screen) = navigation.navigate { it.copy(main = screen, details = null) }

    /** Закрывает карточку; `false` — открывать было нечего. */
    fun closeDetails(): Boolean {
        if (!hasDetails) return false
        navigation.dismissDetails()
        return true
    }

    fun setDual(dual: Boolean) = navigation.setMode(modeOf(dual))

    private fun modeOf(dual: Boolean) = if (dual) ChildPanelsMode.DUAL else ChildPanelsMode.SINGLE
}
