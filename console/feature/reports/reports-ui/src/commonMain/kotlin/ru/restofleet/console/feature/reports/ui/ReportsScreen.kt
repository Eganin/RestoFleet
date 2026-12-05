package ru.restofleet.console.feature.reports.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import ru.restofleet.console.core.ui.EmptyState
import ru.restofleet.console.core.ui.ErrorState
import ru.restofleet.console.core.ui.FileSaver
import ru.restofleet.console.core.ui.ObserveEffects
import ru.restofleet.console.feature.reports.domain.ReportPeriod
import ru.restofleet.console.feature.reports.ui.viewmodel.AuditUi
import ru.restofleet.console.feature.reports.ui.viewmodel.ChoiceUi
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsEffect
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsIntent
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsUiState
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsViewModel
import ru.restofleet.console.feature.reports.ui.viewmodel.TableUi

@Composable
fun ReportsContainer(viewModel: ReportsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.uiState.collectAsState()
    ObserveEffects(viewModel.effect) {
        when (it) {
            is ReportsEffect.SaveCsv ->
                viewModel.onIntent(ReportsIntent.User.ExportSaved(FileSaver.save(it.file.name, it.file.bytes)))
        }
    }
    ReportsScreen(state, viewModel::onIntent, modifier)
}

/** Отчёты (FR-CN-14): вкладки, период, ресторан, таблица, «Экспорт CSV»; вкладка «Аудит» с фильтрами и страницами. */
@Composable
fun ReportsScreen(state: ReportsUiState, onIntent: (ReportsIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = RfTheme.colors
    Column(
        modifier.fillMaxSize().padding(horizontal = RfSpacing.L),
        verticalArrangement = Arrangement.spacedBy(RfSpacing.S),
    ) {
        Text("Отчёты и аудит", color = colors.fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
            state.tabs.forEach { t -> FilterChip(t.selected, { onIntent(ReportsIntent.User.SelectTab(t.tab)) }, { Text(t.title) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
            state.periods.forEach { p ->
                FilterChip(
                    p.selected,
                    { onIntent(ReportsIntent.User.SelectPeriod(ReportPeriod.valueOf(p.id.orEmpty()))) },
                    { Text(p.title) },
                )
            }
            TextButton(onClick = { onIntent(ReportsIntent.User.Refresh) }) { Text("Обновить") }
            if (state.table != null) {
                Button(onClick = { onIntent(ReportsIntent.User.Export) }, enabled = state.canExport) {
                    Text(if (state.exporting) "Формирование…" else "Экспорт CSV")
                }
            }
        }
        state.notice?.let { notice ->
            Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
                Text(notice, color = colors.fg, fontSize = 14.sp)
                TextButton(onClick = { onIntent(ReportsIntent.User.DismissNotice) }) { Text("Скрыть") }
            }
        }
        if (state.restaurants.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
                state.restaurants.forEach { r ->
                    FilterChip(r.selected, { onIntent(ReportsIntent.User.SelectRestaurant(r.id)) }, { Text(r.title) })
                }
            }
        }
        state.audit?.let { AuditFilters(it, onIntent) }
        when {
            state.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            state.errorText != null -> ErrorState(state.errorText, { onIntent(ReportsIntent.User.Refresh) })
            state.emptyText != null -> EmptyState(state.emptyText)
            state.audit != null -> AuditList(state.audit, onIntent)
            state.table != null -> Table(state.table)
        }
    }
}

@Composable
private fun Table(table: TableUi) {
    val colors = RfTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(vertical = RfSpacing.XS)) {
            table.columns.forEach { Text(it, color = colors.muted, fontSize = 12.sp, modifier = Modifier.weight(1f)) }
        }
        table.rows.forEach { cells ->
            Row(Modifier.fillMaxWidth().padding(vertical = RfSpacing.XS)) {
                cells.forEach { Text(it, color = colors.fg, fontSize = 13.sp, modifier = Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun AuditFilters(audit: AuditUi, onIntent: (ReportsIntent) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = audit.user,
            onValueChange = { onIntent(ReportsIntent.User.AuditUserChanged(it)) },
            label = { Text("Пользователь") },
            singleLine = true,
        )
        Button(onClick = { onIntent(ReportsIntent.User.ApplyAuditFilter) }) { Text("Найти") }
    }
    ChoiceRow(audit.actions) { onIntent(ReportsIntent.User.AuditActionChanged(it)) }
    ChoiceRow(audit.objectTypes) { onIntent(ReportsIntent.User.AuditObjectChanged(it)) }
}

@Composable
private fun ChoiceRow(choices: List<ChoiceUi>, onPick: (String?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RfSpacing.S)) {
        choices.forEach { c -> FilterChip(c.selected, { onPick(c.id) }, { Text(c.title) }) }
    }
}

@Composable
private fun AuditList(audit: AuditUi, onIntent: (ReportsIntent) -> Unit) {
    val colors = RfTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        audit.rows.forEach { r ->
            Column(
                Modifier.fillMaxWidth().clickable(enabled = r.canOpen) { onIntent(ReportsIntent.User.OpenAuditRow(r.id)) }
                    .padding(vertical = RfSpacing.S),
            ) {
                Text("${r.time} · ${r.who} · ${r.action}", color = colors.fg, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                Text(r.summary + if (r.canOpen) " →" else "", color = colors.fg, fontSize = 13.sp)
                Text(r.target, color = colors.muted, fontSize = 12.sp)
                r.details.forEach { Text(it, color = colors.muted, fontSize = 12.sp) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(RfSpacing.S), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onIntent(ReportsIntent.User.PrevPage) }, enabled = audit.hasPrev) { Text("← Назад") }
            Text("Страница ${audit.page}", color = colors.muted)
            TextButton(onClick = { onIntent(ReportsIntent.User.NextPage) }, enabled = audit.hasNext) { Text("Вперёд →") }
        }
    }
}
