package ru.restofleet.console.feature.profiles.ui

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
import androidx.compose.material3.OutlinedTextField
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
import ru.restofleet.console.feature.profiles.ui.viewmodel.NodeUi
import ru.restofleet.console.feature.profiles.ui.viewmodel.ProfilesIntent
import ru.restofleet.console.feature.profiles.ui.viewmodel.ProfilesUiState
import ru.restofleet.console.feature.profiles.ui.viewmodel.ProfilesViewModel

@Composable
fun ProfilesContainer(viewModel: ProfilesViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    ProfilesScreen(state, viewModel::onIntent, modifier)
}

/** Слои профилей параметров (FR-CN-12): «Глобальный · Роли · Рестораны»; метка «●» — слой уже задан. */
@Composable
fun ProfilesScreen(state: ProfilesUiState, onIntent: (ProfilesIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = RfTheme.colors
    Column(modifier.fillMaxSize().padding(horizontal = RfSpacing.L), verticalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
        Text("Профили параметров", color = colors.fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        when {
            state.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            state.errorText != null -> ErrorState(state.errorText, { onIntent(ProfilesIntent.User.Refresh) })
            else -> LazyColumn(Modifier.fillMaxSize()) {
                item { Node(state.global, onIntent) }
                item { Header("Роли") }
                items(state.roles, key = { it.ref.toString() }) { Node(it, onIntent) }
                item {
                    Header("Рестораны")
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = { onIntent(ProfilesIntent.User.SearchChanged(it)) },
                        label = { Text("Название или код") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                items(state.restaurants, key = { it.ref.toString() }) { Node(it, onIntent) }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(text, color = RfTheme.colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = RfSpacing.M, bottom = RfSpacing.XS))
}

@Composable
private fun Node(node: NodeUi, onIntent: (ProfilesIntent) -> Unit) {
    val colors = RfTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable { onIntent(ProfilesIntent.User.Open(node.ref)) }.padding(vertical = RfSpacing.S),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(node.title, color = if (node.selected) colors.accent else colors.fg, fontWeight = FontWeight.Medium)
            node.subtitle?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
        }
        if (node.hasLayer) Text("●", color = colors.ok)
    }
}
