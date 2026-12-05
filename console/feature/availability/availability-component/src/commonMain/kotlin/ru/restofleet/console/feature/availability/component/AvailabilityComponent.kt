package ru.restofleet.console.feature.availability.component

import androidx.compose.runtime.Composable
import com.arkivanov.decompose.ComponentContext
import ru.restofleet.console.core.decompose.ContentComponent
import ru.restofleet.console.core.decompose.retainedViewModel
import ru.restofleet.console.feature.availability.ui.AvailabilityContainer
import ru.restofleet.console.feature.availability.ui.api.IAvailabilityRouter
import ru.restofleet.console.feature.availability.ui.viewmodel.AvailabilityViewModel

sealed interface AvailabilityOutput {
    data class OpenIncident(val incidentId: String) : AvailabilityOutput

    data class OpenRestaurantDevices(val restaurantId: String, val name: String) : AvailabilityOutput
}

class AvailabilityComponent(
    componentContext: ComponentContext,
    createViewModel: (IAvailabilityRouter) -> AvailabilityViewModel,
    private val output: (AvailabilityOutput) -> Unit,
) : ContentComponent, ComponentContext by componentContext {
    private val router = object : IAvailabilityRouter {
        override fun openIncident(incidentId: String) = output(AvailabilityOutput.OpenIncident(incidentId))

        override fun openRestaurantDevices(restaurantId: String, name: String) =
            output(AvailabilityOutput.OpenRestaurantDevices(restaurantId, name))
    }
    private val viewModel = retainedViewModel { createViewModel(router) }

    @Composable
    override fun Content() {
        AvailabilityContainer(viewModel)
    }
}

fun interface AvailabilityComponentFactory {
    fun create(componentContext: ComponentContext, output: (AvailabilityOutput) -> Unit): ContentComponent
}
