package ru.restofleet.console.feature.rules.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme
import ru.restofleet.console.core.ui.ErrorState
import ru.restofleet.console.core.ui.RuleBadge
import ru.restofleet.console.feature.rules.ui.viewmodel.RulesIntent
import ru.restofleet.console.feature.rules.ui.viewmodel.RulesUiState
import ru.restofleet.console.feature.rules.ui.viewmodel.RulesViewModel

@Composable
fun RulesContainer(viewModel: RulesViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    RulesScreen(state, viewModel::onIntent, modifier)
}

/** Каталог правил (FR-CN-13): R-01…R-12, число переопределений по областям. */
@Composable
fun RulesScreen(state: RulesUiState, onIntent: (RulesIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = RfTheme.colors
    Column(modifier.fillMaxSize().padding(horizontal = RfSpacing.L)) {
        Text("Правила тревог", color = colors.fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        when {
            state.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            state.errorText != null -> ErrorState(state.errorText, { onIntent(RulesIntent.User.Refresh) })
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(state.rows, key = { it.ruleId }) { row ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onIntent(RulesIntent.User.Open(row.ruleId)) }.padding(vertical = RfSpacing.S),
                        horizontalArrangement = Arrangement.spacedBy(RfSpacing.M),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RuleBadge(row.ruleId)
                        Column(Modifier.weight(1f)) {
                            Text(row.title, color = if (row.selected) colors.accent else colors.fg, fontWeight = FontWeight.Medium)
                            Text(row.overrides, color = colors.muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
