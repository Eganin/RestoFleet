package ru.restofleet.console.feature.reports.ui.api

interface IReportsRouter {
    fun openDevice(deviceId: String)

    fun openRestaurant(restaurantId: String)

    fun openIncident(incidentId: String)
}
