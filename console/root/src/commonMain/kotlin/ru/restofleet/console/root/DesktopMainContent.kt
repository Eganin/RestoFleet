package ru.restofleet.console.root

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.ExperimentalDecomposeApi
import com.arkivanov.decompose.extensions.compose.stack.Children
import com.arkivanov.decompose.extensions.compose.stack.animation.fade
import com.arkivanov.decompose.extensions.compose.stack.animation.stackAnimation
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.arkivanov.decompose.router.panels.isDual
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme
import ru.restofleet.console.core.ui.EmptyState

private val RAIL_WIDTH = 96.dp
private const val MAIN_WEIGHT = 0.42f
private const val DETAILS_WEIGHT = 0.58f

/** Главный экран Desktop: боковая навигация и секция со списком и карточкой рядом. */
@Composable
fun DesktopMainContent(component: DesktopMainComponent, modifier: Modifier = Modifier) {
    val sections by component.sections.subscribeAsState()
    val stack by component.stack.subscribeAsState()
    BoxWithConstraints(modifier.fillMaxSize().background(RfTheme.colors.bg)) {
        LaunchedEffect(maxWidth) { component.onWindowWidth(maxWidth.value.toInt()) }
        Row(Modifier.fillMaxSize()) {
            NavigationRail(modifier = Modifier.width(RAIL_WIDTH).fillMaxHeight(), containerColor = RfTheme.colors.surface) {
                sections.forEach { section ->
                    NavigationRailItem(
                        selected = section == stack.active.configuration,
                        onClick = { component.select(section) },
                        icon = { Text(section.glyph) },
                        label = { Text(section.title) },
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (sections.isEmpty()) {
                    EmptyState(title = "Нет доступных разделов", hint = "Проверьте права пользователя")
                } else {
                    Children(stack = stack, animation = stackAnimation(fade())) { SectionContent(it.instance) }
                }
            }
        }
    }
}

/** Список слева и карточка справа; в узком окне — одна панель (карточка закрывает список). */
@OptIn(ExperimentalDecomposeApi::class)
@Composable
private fun SectionContent(section: SectionComponent) {
    val panels by section.panels.subscribeAsState()
    val details = panels.details
    if (panels.mode.isDual) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(MAIN_WEIGHT).fillMaxHeight()) { panels.main.instance.component.Content() }
            Box(Modifier.width(1.dp).fillMaxHeight().background(RfTheme.colors.line))
            Box(Modifier.weight(DETAILS_WEIGHT).fillMaxHeight()) {
                if (details == null) {
                    EmptyState(title = "Выберите элемент списка", hint = "Карточка откроется здесь")
                } else {
                    DetailsPanel(section) { details.instance.component.Content() }
                }
            }
        }
    } else {
        if (details == null) {
            panels.main.instance.component.Content()
        } else {
            DetailsPanel(section) { details.instance.component.Content() }
        }
    }
}

@Composable
private fun DetailsPanel(section: SectionComponent, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = RfSpacing.S), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { section.closeDetails() }) { Text("✕ Закрыть") }
        }
        HorizontalDivider(color = RfTheme.colors.line)
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}
