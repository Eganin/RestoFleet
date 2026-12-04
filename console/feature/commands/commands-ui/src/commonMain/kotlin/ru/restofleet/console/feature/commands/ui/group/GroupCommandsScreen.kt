package ru.restofleet.console.feature.commands.ui.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme

@Composable
fun GroupCommandsContainer(viewModel: GroupCommandsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    GroupCommandsScreen(state, viewModel::onIntent, modifier)
}

/** Блок «Команда устройствам ресторана» для карточки ресторана: тип, параметры, роли, прогресс. */
@Composable
fun GroupCommandsScreen(state: GroupUiState, onIntent: (GroupIntent) -> Unit, modifier: Modifier = Modifier) {
    if (!state.visible) return
    val colors = RfTheme.colors
    Column(modifier.fillMaxWidth().padding(vertical = RfSpacing.M), verticalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
        Text(state.title, color = colors.fg, fontWeight = FontWeight.SemiBold)
        state.types.forEach { t ->
            Column {
                FilterChip(
                    selected = t.selected,
                    enabled = t.enabled,
                    onClick = { onIntent(GroupIntent.User.SelectType(t.type)) },
                    label = { Text(t.title) },
                )
                t.reason?.let { Text(it, color = colors.muted, fontSize = 12.sp) }
            }
        }
        state.fields.forEach { f ->
            OutlinedTextField(
                value = f.value,
                onValueChange = { onIntent(GroupIntent.User.ParamChanged(f.key, it)) },
                label = { Text(f.label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text("Роли (пусто — все)", color = colors.muted, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
            state.roles.forEach { r ->
                FilterChip(selected = r.selected, onClick = { onIntent(GroupIntent.User.ToggleRole(r.role)) }, label = { Text(r.title) })
            }
        }
        Text(state.targetText, color = colors.muted, fontSize = 13.sp)
        state.errorText?.let { Text(it, color = colors.crit) }
        Button(onClick = { onIntent(GroupIntent.User.Send) }, enabled = state.canSend) {
            Text(if (state.sending) "Отправка…" else "Отправить всем")
        }
        state.progress?.let { p ->
            LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth())
            Text(p.text, color = colors.fg, fontSize = 13.sp)
        }
    }
    state.confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { onIntent(GroupIntent.User.CancelConfirm) },
            title = { Text(c.title) },
            text = {
                OutlinedTextField(
                    value = c.input,
                    onValueChange = { onIntent(GroupIntent.User.ConfirmInputChanged(it)) },
                    label = { Text("Введите название ресторана: ${c.expectedName}") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = { onIntent(GroupIntent.User.ConfirmSend) }, enabled = c.canConfirm) { Text("Подтвердить") }
            },
            dismissButton = { TextButton(onClick = { onIntent(GroupIntent.User.CancelConfirm) }) { Text("Отмена") } },
        )
    }
}
