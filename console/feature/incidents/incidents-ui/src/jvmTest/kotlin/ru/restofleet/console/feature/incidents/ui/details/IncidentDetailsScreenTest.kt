package ru.restofleet.console.feature.incidents.ui.details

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

/** RV-11 (ДМ18): «Подтвердить» инцидента — только с правом `incident.manage` (наблюдатель его не видит, реш. 671). */
@OptIn(ExperimentalTestApi::class)
class IncidentDetailsScreenTest {
    private val open = IncidentDetailsUiState(
        loading = false, errorText = null, title = "Сбой API", statusText = "Открыт", statusTone = StatusTone.Crit,
        ruleId = "R-05", restaurants = "MSK-01", explanation = listOf("Нет ответа"), errorsLine = null, ackInfo = null,
        canAcknowledge = true, comment = "", commentError = null, acknowledging = false, ackErrorText = null,
    )

    private fun buttons(gate: PermissionGate): Int {
        var count = -1
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalPermissions provides gate) {
                    RfTheme(dark = false) { IncidentDetailsScreen(open, {}) }
                }
            }
            count = onAllNodesWithText("Подтвердить").fetchSemanticsNodes().size
        }
        return count
    }

    @Test
    fun `observer without incident manage does not see the acknowledge button`() {
        assertThat(buttons(PermissionGate(setOf(Rights.INCIDENT_READ)))).isEqualTo(0)
    }

    @Test
    fun `support with incident manage sees the acknowledge button`() {
        assertThat(buttons(PermissionGate(setOf(Rights.INCIDENT_READ, Rights.INCIDENT_MANAGE)))).isEqualTo(1)
    }
}
