package ru.restofleet.console.feature.devicedetails.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import ru.restofleet.console.core.common.PermissionGate
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.designsystem.RfTheme
import ru.restofleet.console.core.designsystem.StatusTone
import ru.restofleet.console.core.ui.LocalPermissions
import ru.restofleet.console.feature.devicedetails.ui.viewmodel.DetailsUiState

/** V-4 ДМ17 (реш. 800): кнопка «Команда» карточки устройства — только с правом `command.send` (реш. 671). */
@OptIn(ExperimentalTestApi::class)
class DeviceDetailsScreenTest {
    private val state = DetailsUiState(
        title = "Кухня-1", subtitle = "MSK-01", statusText = "В сети", statusTone = StatusTone.Ok, rules = emptyList(),
        tabs = listOf("Состояние", "Проверки", "События", "Тень"), selectedTab = 0, tiles = emptyList(),
        chart = emptyList(), chartThreshold = 20.0, chartCaption = "", footer = "", probesLast = emptyList(),
        probeRows = emptyList(), probesLoaded = true, probesErrorText = null, eventRows = emptyList(),
        eventsLoaded = true, canLoadMoreEvents = false, eventsErrorText = null, loading = false, errorText = null,
        commandSheet = false, commandsEnabled = true, shadowSelected = false,
    )

    private fun commandButtons(gate: PermissionGate): Int {
        var count = -1
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalPermissions provides gate) {
                    RfTheme(dark = false) { DeviceDetailsScreen(state, {}, {}, {}) }
                }
            }
            count = onAllNodesWithText("Команда").fetchSemanticsNodes().size
        }
        return count
    }

    @Test
    fun `observer without command send does not see the command button`() {
        assertThat(commandButtons(PermissionGate(setOf(Rights.DEVICE_READ)))).isEqualTo(0)
    }

    @Test
    fun `support with command send sees the command button`() {
        assertThat(commandButtons(PermissionGate(setOf(Rights.DEVICE_READ, Rights.COMMAND_SEND)))).isEqualTo(1)
    }
}
