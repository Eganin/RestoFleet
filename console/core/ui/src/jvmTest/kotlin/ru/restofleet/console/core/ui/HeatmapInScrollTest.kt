package ru.restofleet.console.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import org.junit.Test
import ru.restofleet.console.core.designsystem.RfTheme

/**
 * V-1 (ДМ17): экран «Доступность» прокручивается целиком (`verticalScroll`), и тепловая карта с данными внутри него
 * роняла консоль — вложенная вертикальная прокрутка получала бесконечную высоту.
 */
@OptIn(ExperimentalTestApi::class)
class HeatmapInScrollTest {
    @Test
    fun `heatmap with rows renders inside a vertically scrolled screen`() = runComposeUiTest {
        val rows = (1..30).map { HeatmapRow("Ресторан $it", List(24) { c -> c % 3 }) }
        setContent {
            RfTheme(dark = false) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Heatmap(rows, listOf(Color.Green, Color.Yellow, Color.Red), List(24) { "$it" }, null, { _, _ -> })
                }
            }
        }

        onNodeWithText("Ресторан 1").assertIsDisplayed()
    }
}
