package ru.restofleet.console.feature.restaurants.ui.api

interface IRestaurantsRouter {
    /** Открыть ресторан: на Android — его устройства, на Desktop — карточка рядом со списком (решает родитель). */
    fun openRestaurant(restaurantId: String, name: String)

    /** Начать создание ресторана (Desktop, FR-CN-15). */
    fun createRestaurant()
}

interface IRestaurantCardRouter {
    /** Открыть устройства ресторана. */
    fun openDevices(restaurantId: String, name: String)
}
