package ru.restofleet.console.feature.rules.ui.details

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme
import ru.restofleet.console.core.ui.ErrorState
import ru.restofleet.console.feature.rules.domain.RuleScope

@Composable
fun RuleDetailsContainer(viewModel: RuleDetailsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    RuleDetailsScreen(state, viewModel::onIntent, modifier)
}

/** Правило: переопределения по областям и форма (область, ссылка, параметры по спецификации, длительность, рабочие часы). */
@Composable
fun RuleDetailsScreen(state: DetailsUiState, onIntent: (DetailsIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = RfTheme.colors
    when {
        state.loading -> Box(modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        state.loadErrorText != null -> ErrorState(state.loadErrorText, { onIntent(DetailsIntent.User.Refresh) }, modifier)
        else -> Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(RfSpacing.L),
            verticalArrangement = Arrangement.spacedBy(RfSpacing.S),
        ) {
            Text(state.title, color = colors.fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(state.defaultsText, color = colors.muted, fontSize = 13.sp)
            state.noticeText?.let { Text(it, color = colors.warn) }
            state.saveErrorText?.let { Text(it, color = colors.crit) }
            if (state.overrides.isEmpty()) Text("Переопределений нет: действует значение по умолчанию", color = colors.muted)
            state.overrides.forEach { o ->
                Column(Modifier.fillMaxWidth()) {
                    Text(o.title, color = if (o.enabled) colors.fg else colors.muted, fontWeight = FontWeight.Medium)
                    Text(o.text, color = colors.muted, fontSize = 13.sp)
                    if (!state.readOnly) {
                        Row {
                            if (o.deleting) {
                                Text("Удалить?", color = colors.crit, modifier = Modifier.padding(top = RfSpacing.S, end = RfSpacing.S))
                                TextButton(onClick = { onIntent(DetailsIntent.User.ConfirmDelete) }) { Text("Да, удалить") }
                                TextButton(onClick = { onIntent(DetailsIntent.User.CancelDelete) }) { Text("Нет") }
                            } else {
                                TextButton(onClick = { onIntent(DetailsIntent.User.Edit(o.id)) }) { Text("Изменить") }
                                TextButton(onClick = { onIntent(DetailsIntent.User.RequestDelete(o.id)) }) { Text("Удалить") }
                            }
                        }
                    }
                }
            }
            if (state.form == null && !state.readOnly) {
                Button(onClick = { onIntent(DetailsIntent.User.Add) }) { Text("Добавить переопределение") }
            }
            if (state.readOnly) Text("Только просмотр: правила изменяет администратор", color = colors.muted, fontSize = 13.sp)
            state.form?.let { Form(it, state, onIntent) }
        }
    }
}

@Composable
private fun Form(form: FormUi, state: DetailsUiState, onIntent: (DetailsIntent) -> Unit) {
    val colors = RfTheme.colors
    Text(form.title, color = colors.fg, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
        form.scopes.forEach { c ->
            FilterChip(
                selected = c.selected,
                enabled = form.scopeEditable,
                onClick = { onIntent(DetailsIntent.User.ScopeChanged(RuleScope.entries.first { it.wire == c.value })) },
                label = { Text(c.title) },
            )
        }
    }
    form.refChoices.forEach { c ->
        FilterChip(c.selected, { onIntent(DetailsIntent.User.RefChanged(c.value)) }, { Text(c.title) }, enabled = form.scopeEditable)
    }
    form.refError?.let { Text(it, color = colors.crit, fontSize = 12.sp) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
        Switch(form.enabled, { onIntent(DetailsIntent.User.EnabledChanged(it)) })
        Text("Правило включено", color = colors.fg)
    }
    form.params.forEach { p ->
        OutlinedTextField(
            value = p.value,
            onValueChange = { onIntent(DetailsIntent.User.ParamChanged(p.key, it)) },
            label = { Text(p.label) },
            isError = p.errorText != null,
            supportingText = { Text(p.errorText ?: p.hint) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (form.showDuration) {
        OutlinedTextField(
            value = form.duration,
            onValueChange = { onIntent(DetailsIntent.User.DurationChanged(it)) },
            label = { Text("Условие держится, с (0 — сразу)") },
            isError = form.durationError != null,
            supportingText = form.durationError?.let { { Text(it) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (form.showWorkHours) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
            Switch(form.workHoursOnly, { onIntent(DetailsIntent.User.WorkHoursChanged(it)) })
            Text("Только в рабочие часы ресторана", color = colors.fg)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
        Button(onClick = { onIntent(DetailsIntent.User.Save) }, enabled = state.canSave) {
            Text(if (state.saving) "Сохранение…" else "Сохранить")
        }
        TextButton(onClick = { onIntent(DetailsIntent.User.Cancel) }) { Text("Отмена") }
    }
}
