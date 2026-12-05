package ru.restofleet.console.feature.profiles.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ru.restofleet.console.core.designsystem.RfFonts
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme
import ru.restofleet.console.core.ui.ErrorState
import ru.restofleet.console.feature.profiles.domain.FieldKind

@Composable
fun ProfileEditorContainer(viewModel: ProfileEditorViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    ProfileEditorScreen(state, viewModel::onIntent, modifier)
}

/**
 * Редактор слоя профиля (FR-CN-12): у каждого поля — «задано здесь» / наследуется, значение нижнего слоя, итог и его
 * источник; режим JSON; «Применено X из Y» со списком неприменивших устройств.
 */
@Composable
fun ProfileEditorScreen(state: EditorUiState, onIntent: (EditorIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = RfTheme.colors
    when {
        state.loading -> Box(modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        state.loadErrorText != null -> ErrorState(state.loadErrorText, { onIntent(EditorIntent.User.Refresh) }, modifier)
        else -> Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(RfSpacing.L),
            verticalArrangement = Arrangement.spacedBy(RfSpacing.S),
        ) {
            Text(state.title, color = colors.fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(state.versionText, color = colors.muted, fontSize = 13.sp)
            state.appliedText?.let { applied ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
                    Text(applied, color = colors.fg, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { onIntent(EditorIntent.User.RefreshApplied) }) { Text("Обновить") }
                }
                state.pending.forEach { Text("• $it", color = colors.muted, fontSize = 13.sp) }
                state.appliedErrors.forEach { Text("• $it", color = colors.warn, fontSize = 13.sp) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
                FilterChip(state.mode == EditorMode.Form, { onIntent(EditorIntent.User.ModeChanged(EditorMode.Form)) }, { Text("Форма") })
                FilterChip(state.mode == EditorMode.Json, { onIntent(EditorIntent.User.ModeChanged(EditorMode.Json)) }, { Text("JSON") })
            }
            state.formErrorText?.let { Text(it, color = colors.crit) }
            if (state.mode == EditorMode.Json) {
                OutlinedTextField(
                    value = state.json,
                    onValueChange = { onIntent(EditorIntent.User.JsonChanged(it)) },
                    enabled = !state.readOnly,
                    label = { Text("Слой профиля (null — удалить ключ нижнего слоя)") },
                    textStyle = TextStyle(fontFamily = RfFonts.Mono, fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 10,
                )
            } else {
                state.rows.forEach { row -> FieldRow(row, state.readOnly, onIntent) }
            }
            state.saveErrorText?.let { Text(it, color = colors.crit) }
            state.noticeText?.let { Text(it, color = if (it.startsWith("Сохранено")) colors.ok else colors.warn) }
            if (!state.readOnly) {
                Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
                    Button(onClick = { onIntent(EditorIntent.User.Save) }, enabled = state.canSave) {
                        Text(if (state.saving) "Сохранение…" else "Сохранить")
                    }
                    TextButton(onClick = { onIntent(EditorIntent.User.Revert) }, enabled = state.canRevert) { Text("Отмена") }
                }
            } else {
                Text("Только просмотр: профили изменяет администратор", color = colors.muted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun FieldRow(row: FieldRowUi, readOnly: Boolean, onIntent: (EditorIntent) -> Unit) {
    val colors = RfTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RfSpacing.XS)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
            Switch(checked = row.setHere, onCheckedChange = { onIntent(EditorIntent.User.SetHere(row.key, it)) }, enabled = !readOnly)
            Text(row.title, color = colors.fg, fontWeight = FontWeight.Medium)
        }
        if (row.setHere) {
            if (row.kind == FieldKind.Bool) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = row.text.trim().lowercase() == "true",
                        onCheckedChange = { onIntent(EditorIntent.User.TextChanged(row.key, it.toString())) },
                        enabled = !readOnly,
                    )
                    Text(if (row.text.trim().lowercase() == "true") "включено" else "выключено", color = colors.fg)
                }
            } else {
                OutlinedTextField(
                    value = row.text,
                    onValueChange = { onIntent(EditorIntent.User.TextChanged(row.key, it)) },
                    enabled = !readOnly,
                    isError = row.errorText != null,
                    singleLine = row.kind == FieldKind.Number || row.kind == FieldKind.Text,
                    textStyle = TextStyle(fontFamily = if (row.kind == FieldKind.Json) RfFonts.Mono else FontFamily.Default),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        row.errorText?.let { Text(it, color = colors.crit, fontSize = 12.sp) }
        Text("Итог: ${row.effective} · ${row.sourceText}", color = colors.muted, fontSize = 12.sp)
        row.inheritedText?.let { Text(it, color = colors.muted, fontSize = 12.sp) }
        if (!readOnly && !row.setHere) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(row.removed, { onIntent(EditorIntent.User.Remove(row.key, it)) })
                Text("Удалить значение нижнего слоя", color = colors.muted, fontSize = 12.sp)
            }
        }
    }
}
