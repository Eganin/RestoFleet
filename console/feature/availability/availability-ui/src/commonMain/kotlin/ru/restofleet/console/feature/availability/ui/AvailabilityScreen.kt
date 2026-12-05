package ru.restofleet.console.feature.availability.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.restofleet.console.core.designsystem.RfRadius
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme
import ru.restofleet.console.core.ui.EmptyState
import ru.restofleet.console.core.ui.ErrorState
import ru.restofleet.console.core.ui.Heatmap
import ru.restofleet.console.core.ui.HeatmapRow
import ru.restofleet.console.core.ui.MetricTile
import ru.restofleet.console.feature.availability.ui.viewmodel.AvailabilityIntent
import ru.restofleet.console.feature.availability.ui.viewmodel.AvailabilityUiState
import ru.restofleet.console.feature.availability.ui.viewmodel.AvailabilityViewModel
import ru.restofleet.console.feature.availability.domain.AvailabilityPeriod
import ru.restofleet.console.feature.availability.domain.AvailabilityTarget

@Composable
fun AvailabilityContainer(viewModel: AvailabilityViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    AvailabilityScreen(state, viewModel::onIntent, modifier)
}

/**
 * Доступность (FR-CN-11): цель (api · kds · ref · шлюз), период, плитки итогов, тепловая карта «рестораны × время»
 * и панель выбранной ячейки с переходом к инциденту и устройствам ресторана.
 */
@Composable
fun AvailabilityScreen(state: AvailabilityUiState, onIntent: (AvailabilityIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = RfTheme.colors
    // Порядок — AvailabilityLevel.ordinal: отлично, хорошо, просадка, плохо, нет данных
    val palette = listOf(colors.ok, colors.okSoft, colors.warn, colors.crit, colors.line)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(RfSpacing.L),
        verticalArrangement = Arrangement.spacedBy(RfSpacing.S),
    ) {
        Text("Доступность бэкенда", color = colors.fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
            state.targets.forEach { t ->
                FilterChip(
                    selected = t.selected,
                    onClick = { onIntent(AvailabilityIntent.User.SelectTarget(AvailabilityTarget.entries.first { it.wire == t.id })) },
                    label = { Text(t.title) },
                )
            }
            state.periods.forEach { p ->
                FilterChip(
                    selected = p.selected,
                    onClick = { onIntent(AvailabilityIntent.User.SelectPeriod(AvailabilityPeriod.valueOf(p.id))) },
                    label = { Text(p.title) },
                )
            }
            TextButton(onClick = { onIntent(AvailabilityIntent.User.Refresh) }) { Text("Обновить") }
        }
        when {
            state.loading -> Box(Modifier.fillMaxWidth().padding(RfSpacing.XL), Alignment.Center) { CircularProgressIndicator() }
            state.errorText != null && state.rows.isEmpty() -> ErrorState(state.errorText, { onIntent(AvailabilityIntent.User.Refresh) })
            state.emptyText != null -> EmptyState(state.emptyText)
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
                    state.tiles.forEach { t -> MetricTile(t.label, t.value, Modifier.weight(1f), caption = t.hint) }
                }
                Heatmap(
                    rows = state.rows.map { HeatmapRow(it.name, it.levels, it.bands) },
                    palette = palette,
                    columnLabels = state.columnLabels,
                    selected = state.selected?.let { it.row to it.column },
                    onCell = { r, c -> onIntent(AvailabilityIntent.User.SelectCell(r, c)) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.M), verticalAlignment = Alignment.CenterVertically) {
                    state.legend.forEach { l ->
                        Box(Modifier.size(12.dp).background(palette[l.level], RoundedCornerShape(RfRadius.S)))
                        Text(l.text, color = colors.muted, fontSize = 12.sp)
                    }
                }
                state.cell?.let { c ->
                    Column(
                        Modifier.fillMaxWidth().background(colors.surface2, RoundedCornerShape(RfRadius.M)).padding(RfSpacing.M),
                        verticalArrangement = Arrangement.spacedBy(RfSpacing.XS),
                    ) {
                        Text(c.title, color = colors.fg, fontWeight = FontWeight.SemiBold)
                        Text(c.ratioText, color = colors.fg)
                        Text("${c.p95Text} · ${c.samplesText}", color = colors.muted, fontSize = 13.sp)
                        c.incidents.forEach { i ->
                            TextButton(onClick = { onIntent(AvailabilityIntent.User.OpenIncident(i.id)) }) { Text("Инцидент: ${i.text} →") }
                        }
                        Row {
                            TextButton(onClick = { onIntent(AvailabilityIntent.User.OpenDevices) }) { Text("Устройства ресторана →") }
                            TextButton(onClick = { onIntent(AvailabilityIntent.User.CloseCell) }) { Text("Закрыть") }
                        }
                    }
                }
            }
        }
    }
}
