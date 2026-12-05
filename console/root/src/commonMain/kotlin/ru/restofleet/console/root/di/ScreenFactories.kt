package ru.restofleet.console.root.di

import com.arkivanov.decompose.childContext
import org.koin.core.scope.Scope
import ru.restofleet.console.feature.alerts.component.AlertsComponentFactory
import ru.restofleet.console.feature.alerts.component.AlertsOutput
import ru.restofleet.console.feature.availability.component.AvailabilityComponentFactory
import ru.restofleet.console.feature.availability.component.AvailabilityOutput
import ru.restofleet.console.feature.commands.component.CommandsComponentFactory
import ru.restofleet.console.feature.commands.component.GroupCommandsComponentFactory
import ru.restofleet.console.feature.dashboard.component.DashboardComponentFactory
import ru.restofleet.console.feature.dashboard.component.DashboardOutput
import ru.restofleet.console.feature.devicedetails.component.DeviceDetailsComponentFactory
import ru.restofleet.console.feature.devicedetails.component.DeviceDetailsOutput
import ru.restofleet.console.feature.devices.component.DevicesComponentFactory
import ru.restofleet.console.feature.devices.component.DevicesOutput
import ru.restofleet.console.feature.devices.domain.DeviceFilter
import ru.restofleet.console.feature.incidents.component.IncidentDetailsComponentFactory
import ru.restofleet.console.feature.incidents.component.IncidentDetailsOutput
import ru.restofleet.console.feature.incidents.component.IncidentsComponentFactory
import ru.restofleet.console.feature.incidents.component.IncidentsOutput
import ru.restofleet.console.feature.profiles.component.ProfileEditorComponentFactory
import ru.restofleet.console.feature.profiles.component.ProfilesComponentFactory
import ru.restofleet.console.feature.profiles.component.ProfilesOutput
import ru.restofleet.console.feature.provisioning.component.ProvisioningComponentFactory
import ru.restofleet.console.feature.reports.component.ReportsComponentFactory
import ru.restofleet.console.feature.reports.component.ReportsOutput
import ru.restofleet.console.feature.reports.domain.ReportTab
import ru.restofleet.console.feature.rules.component.RuleDetailsComponentFactory
import ru.restofleet.console.feature.rules.component.RulesComponentFactory
import ru.restofleet.console.feature.rules.component.RulesOutput
import ru.restofleet.console.feature.provisioning.component.ProvisioningOutput
import ru.restofleet.console.feature.restaurants.component.RestaurantCardComponentFactory
import ru.restofleet.console.feature.restaurants.component.RestaurantsComponentFactory
import ru.restofleet.console.feature.restaurants.component.RestaurantsOutput
import ru.restofleet.console.feature.shadow.component.ShadowComponentFactory
import ru.restofleet.console.root.AlertsHostComponent
import ru.restofleet.console.root.MainNavigator
import ru.restofleet.console.root.Screen
import ru.restofleet.console.root.ScreenFactory
import ru.restofleet.console.root.Tab

/**
 * Связывает `Screen` с фабриками фич и переводит их `Output` в навигацию. Единственное место, где фичи
 * «знакомы» друг с другом; здесь допустим `get()` (composition root).
 */
internal fun Scope.screenFactory(): ScreenFactory {
    val dashboard = get<DashboardComponentFactory>()
    val devices = get<DevicesComponentFactory>()
    val restaurants = get<RestaurantsComponentFactory>()
    val restaurantCards = get<RestaurantCardComponentFactory>()
    val details = get<DeviceDetailsComponentFactory>()
    val shadow = get<ShadowComponentFactory>()
    val commands = get<CommandsComponentFactory>()
    val groupCommands = get<GroupCommandsComponentFactory>()
    val alerts = get<AlertsComponentFactory>()
    val incidents = get<IncidentsComponentFactory>()
    val incidentDetails = get<IncidentDetailsComponentFactory>()
    val provisioning = get<ProvisioningComponentFactory>()
    val availability = get<AvailabilityComponentFactory>()
    val profiles = get<ProfilesComponentFactory>()
    val profileEditors = get<ProfileEditorComponentFactory>()
    val rules = get<RulesComponentFactory>()
    val ruleDetails = get<RuleDetailsComponentFactory>()
    val reports = get<ReportsComponentFactory>()
    return ScreenFactory { context, screen, nav ->
        when (screen) {
            Screen.Dashboard -> dashboard.create(context) { dashboardOutput(it, nav) }
            is Screen.Devices -> devices.create(
                context,
                DeviceFilter(restaurantId = screen.restaurantId, problemsOnly = screen.problemsOnly),
                screen.restaurantName,
            ) { devicesOutput(it, nav) }
            is Screen.DeviceDetails -> details.create(
                context,
                screen.deviceId,
                shadow.create(context.childContext("shadow"), screen.deviceId),
                commands.create(context.childContext("commands"), screen.deviceId),
            ) { if (it == DeviceDetailsOutput.Back) nav.back() }
            Screen.Restaurants -> restaurants.create(context, nav.restaurantEditing) { restaurantsOutput(it, nav) }
            is Screen.RestaurantCard -> restaurantCards.create(
                context,
                screen.restaurantId,
                // «Команда устройствам ресторана» — слот родителя: фича `restaurants` о `commands` не знает
                screen.restaurantId?.let { groupCommands.create(context.childContext("group"), it, screen.restaurantName.orEmpty()) },
            ) { restaurantsOutput(it, nav) }
            Screen.Alerts -> AlertsHostComponent(
                alerts = alerts.create(context.childContext("alerts")) { alertsOutput(it, nav) },
                incidents = incidents.create(context.childContext("incidents")) { incidentsOutput(it, nav) },
            )
            is Screen.IncidentDetails -> incidentDetails.create(context, screen.incidentId) {
                if (it == IncidentDetailsOutput.Back) nav.back()
            }
            Screen.Provisioning -> provisioning.create(context) { if (it == ProvisioningOutput.Back) nav.back() }
            Screen.AlertList -> alerts.create(context) { alertsOutput(it, nav) }
            Screen.IncidentList -> incidents.create(context) { incidentsOutput(it, nav) }
            Screen.Availability -> availability.create(context) { availabilityOutput(it, nav) }
            Screen.Profiles -> profiles.create(context) { profilesOutput(it, nav) }
            is Screen.ProfileEditor -> profileEditors.create(context, screen.scope, screen.ref, screen.title)
            Screen.Rules -> rules.create(context) { rulesOutput(it, nav) }
            is Screen.RuleDetails -> ruleDetails.create(context, screen.ruleId)
            Screen.Reports -> reports.create(context, ReportTab.Restaurants) { reportsOutput(it, nav) }
            Screen.Audit -> reports.create(context, ReportTab.Audit) { reportsOutput(it, nav) }
        }
    }
}

private fun dashboardOutput(output: DashboardOutput, nav: MainNavigator) = when (output) {
    is DashboardOutput.OpenDevice -> nav.open(Screen.DeviceDetails(output.deviceId))
    is DashboardOutput.OpenRestaurant ->
        nav.open(Screen.Devices(output.restaurantId, output.name, problemsOnly = false))
    DashboardOutput.OpenAlerts -> nav.switchTab(Tab.Alerts)
    DashboardOutput.Logout -> nav.logout()
}

private fun devicesOutput(output: DevicesOutput, nav: MainNavigator) = when (output) {
    is DevicesOutput.OpenDevice -> nav.open(Screen.DeviceDetails(output.deviceId))
    DevicesOutput.OpenProvisioning -> nav.open(Screen.Provisioning)
}

private fun availabilityOutput(output: AvailabilityOutput, nav: MainNavigator) = when (output) {
    is AvailabilityOutput.OpenIncident -> nav.open(Screen.IncidentDetails(output.incidentId))
    is AvailabilityOutput.OpenRestaurantDevices ->
        nav.open(Screen.Devices(output.restaurantId, output.name, problemsOnly = false))
}

private fun profilesOutput(output: ProfilesOutput, nav: MainNavigator) = when (output) {
    is ProfilesOutput.OpenEditor -> nav.open(Screen.ProfileEditor(output.scope, output.ref, output.title))
}

private fun rulesOutput(output: RulesOutput, nav: MainNavigator) = when (output) {
    is RulesOutput.OpenRule -> nav.open(Screen.RuleDetails(output.ruleId))
}

private fun reportsOutput(output: ReportsOutput, nav: MainNavigator) = when (output) {
    is ReportsOutput.OpenDevice -> nav.open(Screen.DeviceDetails(output.deviceId))
    is ReportsOutput.OpenRestaurant -> nav.open(Screen.RestaurantCard(output.restaurantId))
    is ReportsOutput.OpenIncident -> nav.open(Screen.IncidentDetails(output.incidentId))
}

private fun alertsOutput(output: AlertsOutput, nav: MainNavigator) = when (output) {
    is AlertsOutput.OpenDevice -> nav.open(Screen.DeviceDetails(output.deviceId))
}

private fun incidentsOutput(output: IncidentsOutput, nav: MainNavigator) = when (output) {
    is IncidentsOutput.OpenIncident -> nav.open(Screen.IncidentDetails(output.incidentId))
}

private fun restaurantsOutput(output: RestaurantsOutput, nav: MainNavigator) = when (output) {
    is RestaurantsOutput.OpenRestaurant -> nav.openRestaurant(output.restaurantId, output.name)
    RestaurantsOutput.CreateRestaurant -> nav.open(Screen.RestaurantCard(null))
    is RestaurantsOutput.OpenRestaurantDevices ->
        nav.open(Screen.Devices(output.restaurantId, output.name, problemsOnly = false))
}
