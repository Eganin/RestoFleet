package ru.restofleet.server.domain.availability.usecase

import ru.restofleet.server.domain.access.RestaurantScope
import ru.restofleet.server.domain.availability.Availability
import ru.restofleet.server.domain.availability.AvailabilityBucket
import ru.restofleet.server.domain.availability.AvailabilityQuery
import ru.restofleet.server.domain.availability.AvailabilityRepository
import ru.restofleet.server.domain.availability.BucketPlan
import ru.restofleet.server.domain.availability.BucketPlanner
import ru.restofleet.server.domain.availability.RestaurantAvailability
import ru.restofleet.server.domain.availability.Window
import ru.restofleet.server.domain.availability.visible
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TimeRange
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.incident.Incident
import ru.restofleet.server.domain.incident.IncidentFilter
import ru.restofleet.server.domain.incident.IncidentRepository
import ru.restofleet.server.domain.restaurant.Restaurant
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.flatMap

/**
 * `GET /availability` (FR-BE-38, CN-11; план 5.2, реш. 657): рестораны области пользователя × корзины по цели и
 * инциденты цели, пересекающие окно. Пустая корзина — `null`, а не 0: «нет данных» не равно «недоступен».
 */
class GetAvailability(
    private val restaurants: RestaurantRepository,
    private val availability: AvailabilityRepository,
    private val incidents: IncidentRepository,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(query: AvailabilityQuery, scope: RestaurantScope): Outcome<Availability, ServerError> {
        val target = query.target.trim()
        val now = clock.nowMillis()
        val plan = when {
            target.isEmpty() -> Outcome.Failure(ServerError.Validation("target", "required"))
            target.length > MAX_TARGET -> Outcome.Failure(ServerError.Validation("target", "too_long"))
            else -> Window.resolve(query.from, query.to, now, DEFAULT_SPAN_MS)
                .flatMap { BucketPlanner.plan(it, query.bucketSec, now) }
        }
        return plan.flatMap { p ->
            tx.inTransaction {
                restaurants.visible(scope, query.restaurant).flatMap { list -> Outcome.Success(load(target, p, list)) }
            }
        }
    }

    private suspend fun load(target: String, plan: BucketPlan, visible: List<Restaurant>): Availability {
        // Только видимые рестораны — уже в SQL (RV-17): наблюдатель не тянет корзины всего флота
        val samples = availability.buckets(target, plan, visible.map { it.id }.toSet())
            .associateBy { it.restaurantId to it.ts }
        val range = TimeRange(plan.from, plan.to)
        val overlapping = incidents.list(IncidentFilter(range = range, target = target), PageRequest.of(MAX_INCIDENTS))
            .sortedWith(compareBy<Incident> { it.startedAt }.thenBy { it.id })
        val starts = plan.starts
        val rows = visible.map { restaurant ->
            val buckets = starts.map { ts ->
                val sample = samples[restaurant.id to ts]
                AvailabilityBucket(ts, sample?.upRatio, sample?.p95, sample?.samples ?: 0)
            }
            RestaurantAvailability(restaurant, buckets, overlapping.filter { restaurant.id in it.restaurants })
        }
        return Availability(target, plan, rows)
    }

    private companion object {
        const val MAX_TARGET = 64
        const val DEFAULT_SPAN_MS = 86_400_000L
        const val MAX_INCIDENTS = PageRequest.MAX_LIMIT
    }
}
