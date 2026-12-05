package ru.restofleet.server.domain.access

import ru.restofleet.server.domain.auth.User
import ru.restofleet.server.domain.restaurant.RestaurantId

/** Кэш `ResolvePrincipal` (реш. 767): пользователь из БД (`null` — нет), рестораны наблюдателя, время чтения. */
internal data class PrincipalEntry(val user: User?, val restaurants: Set<RestaurantId>, val readAt: Long)
