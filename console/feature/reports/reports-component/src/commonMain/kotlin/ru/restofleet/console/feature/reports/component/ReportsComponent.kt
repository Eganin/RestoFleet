package ru.restofleet.console.feature.reports.component

import androidx.compose.runtime.Composable
import com.arkivanov.decompose.ComponentContext
import ru.restofleet.console.core.decompose.ContentComponent
import ru.restofleet.console.core.decompose.retainedViewModel
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.console.feature.reports.ui.ReportsContainer
import ru.restofleet.console.feature.reports.ui.api.IReportsRouter
import ru.restofleet.console.feature.reports.ui.viewmodel.ReportsViewModel

sealed interface ReportsOutput {
    data class OpenDevice(val deviceId: String) : ReportsOutput

    data class OpenRestaurant(val restaurantId: String) : ReportsOutput

    data class OpenIncident(val incidentId: String) : ReportsOutput
}

class ReportsComponent(
    componentContext: ComponentContext,
    createViewModel: (IReportsRouter) -> ReportsViewModel,
    private val output: (ReportsOutput) -> Unit,
) : ContentComponent, ComponentContext by componentContext {
    private val router = object : IReportsRouter {
        override fun openDevice(deviceId: String) = output(ReportsOutput.OpenDevice(deviceId))

        override fun openRestaurant(restaurantId: String) = output(ReportsOutput.OpenRestaurant(restaurantId))

        override fun openIncident(incidentId: String) = output(ReportsOutput.OpenIncident(incidentId))
    }
    private val viewModel = retainedViewModel { createViewModel(router) }

    @Composable
    override fun Content() {
        ReportsContainer(viewModel)
    }
}

/** [audit] — открыть сразу вкладку «Аудит» (секция «Аудит» Desktop), иначе — первый отчёт. */
fun interface ReportsComponentFactory {
    fun create(componentContext: ComponentContext, initialTab: ReportTab, output: (ReportsOutput) -> Unit): ContentComponent
}
