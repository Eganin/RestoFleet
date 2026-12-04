package ru.restofleet.console.feature.restaurants.ui.card

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.restofleet.console.core.designsystem.RfFonts
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme
import ru.restofleet.console.core.ui.ErrorState

@Composable
fun RestaurantCardContainer(
    viewModel: RestaurantCardViewModel,
    modifier: Modifier = Modifier,
    extra: @Composable () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    RestaurantCardScreen(state, viewModel::onIntent, modifier, extra)
}

/**
 * Карточка ресторана (FR-CN-15): поля, часовой пояс, рабочие часы по дням, сохранение. Ошибки — у поля.
 * [extra] — слот родителя (например, «Команда устройствам ресторана»): фича о нём ничего не знает.
 */
@Composable
fun RestaurantCardScreen(
    state: CardUiState,
    onIntent: (CardIntent) -> Unit,
    modifier: Modifier = Modifier,
    extra: @Composable () -> Unit = {},
) {
    val colors = RfTheme.colors
    when {
        state.loading -> Box(modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        state.loadErrorText != null -> ErrorState(state.loadErrorText, { onIntent(CardIntent.User.Refresh) }, modifier)
        else -> Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(RfSpacing.L),
            verticalArrangement = Arrangement.spacedBy(RfSpacing.S),
        ) {
            Text(state.title, color = colors.fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            state.hint?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
            field("Код", state.code, enabled = state.codeEditable) { onIntent(CardIntent.User.FieldChanged(CardField.Code, it)) }
            field("Название", state.name, !state.readOnly) { onIntent(CardIntent.User.FieldChanged(CardField.Name, it)) }
            field("Город", state.city, !state.readOnly) { onIntent(CardIntent.User.FieldChanged(CardField.City, it)) }
            field("Адрес", state.address, !state.readOnly) { onIntent(CardIntent.User.FieldChanged(CardField.Address, it)) }
            field("Часовой пояс", state.timezone, !state.readOnly) { onIntent(CardIntent.User.FieldChanged(CardField.Timezone, it)) }
            state.zoneSuggestions.forEach { zone ->
                Text(
                    zone, color = colors.accent, fontFamily = RfFonts.Mono, fontSize = 13.sp,
                    modifier = Modifier.clickable { onIntent(CardIntent.User.FieldChanged(CardField.Timezone, zone)) },
                )
            }
            WorkHours(state, onIntent)
            state.saveErrorText?.let { Text(it, color = colors.crit) }
            state.savedText?.let { Text(it, color = colors.ok) }
            if (!state.readOnly) {
                Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
                    Button(onClick = { onIntent(CardIntent.User.Save) }, enabled = state.canSave) {
                        Text(if (state.saving) "Сохранение…" else "Сохранить")
                    }
                    TextButton(onClick = { onIntent(CardIntent.User.Revert) }, enabled = state.canRevert) { Text("Отмена") }
                }
            }
            state.devicesText?.let { Text(it, color = colors.muted, fontSize = 13.sp) }
            if (state.canOpenDevices) {
                TextButton(onClick = { onIntent(CardIntent.User.OpenDevices) }) { Text("Устройства ресторана →") }
            }
            extra()
        }
    }
}

@Composable
private fun field(label: String, field: TextFieldUi, enabled: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = field.value,
        onValueChange = onChange,
        label = { Text(label) },
        enabled = enabled,
        isError = field.error != null,
        supportingText = field.error?.let { { Text(it) } },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun WorkHours(state: CardUiState, onIntent: (CardIntent) -> Unit) {
    val colors = RfTheme.colors
    Text("Рабочие часы", color = colors.fg, fontWeight = FontWeight.SemiBold)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = state.alwaysOpen,
            onCheckedChange = { onIntent(CardIntent.User.AlwaysOpenChanged(it)) },
            enabled = !state.readOnly,
        )
        Text("Круглосуточно (часы не заданы)", color = colors.fg)
    }
    if (state.alwaysOpen) return
    state.days.forEach { day ->
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
            Text(day.title, color = colors.muted, modifier = Modifier.width(28.dp).padding(top = RfSpacing.M))
            Column(Modifier.weight(1f)) {
                if (day.intervals.isEmpty()) Text("выходной", color = colors.muted, modifier = Modifier.padding(top = RfSpacing.M))
                day.intervals.forEachIndexed { index, interval ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RfSpacing.XS)) {
                        OutlinedTextField(
                            value = interval.from,
                            onValueChange = { onIntent(CardIntent.User.TimeChanged(day.day, index, true, it)) },
                            enabled = !state.readOnly,
                            isError = interval.error != null,
                            singleLine = true,
                            label = { Text("с") },
                            modifier = Modifier.width(96.dp),
                        )
                        OutlinedTextField(
                            value = interval.to,
                            onValueChange = { onIntent(CardIntent.User.TimeChanged(day.day, index, false, it)) },
                            enabled = !state.readOnly,
                            isError = interval.error != null,
                            singleLine = true,
                            label = { Text("до") },
                            modifier = Modifier.width(96.dp),
                        )
                        if (!state.readOnly) {
                            TextButton(onClick = { onIntent(CardIntent.User.RemoveInterval(day.day, index)) }) { Text("✕") }
                        }
                    }
                    interval.error?.let { Text(it, color = colors.crit, fontSize = 12.sp) }
                }
                day.error?.let { Text(it, color = colors.crit, fontSize = 12.sp) }
            }
            if (day.canAdd) TextButton(onClick = { onIntent(CardIntent.User.AddInterval(day.day)) }) { Text("+") }
        }
    }
    if (!state.readOnly) {
        TextButton(onClick = { onIntent(CardIntent.User.CopyToWeekdays) }) { Text("Копировать понедельник на будни") }
        Text("«до» меньше «с» — интервал через полночь; 24:00 — до конца суток", color = colors.muted, fontSize = 12.sp)
    }
}
