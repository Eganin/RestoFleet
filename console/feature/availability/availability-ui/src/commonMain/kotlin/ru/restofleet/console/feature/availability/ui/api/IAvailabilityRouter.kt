package ru.restofleet.console.feature.availability.ui.api

interface IAvailabilityRouter {
    /** Перейти к инциденту. */
    fun openIncident(incidentId: String)

    /** Перейти к устройствам ресторана. */
    fun openRestaurantDevices(restaurantId: String, name: String)
}
