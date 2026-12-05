package ru.restofleet.console.feature.availability.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.network.apiCall
import ru.restofleet.console.feature.availability.domain.AvailabilityBucket
import ru.restofleet.console.feature.availability.domain.AvailabilityIncident
import ru.restofleet.console.feature.availability.domain.AvailabilityMap
import ru.restofleet.console.feature.availability.domain.AvailabilityRepository
import ru.restofleet.console.feature.availability.domain.AvailabilityTarget
import ru.restofleet.console.feature.availability.domain.RestaurantAvailability
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.map
import ru.restofleet.shared.protocol.rest.console.AvailabilityDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths

class AvailabilityApi(private val client: HttpClient) {
    suspend fun load(
        target: String,
        from: Long,
        to: Long,
        bucketSec: Int,
        restaurantId: String?,
    ): Outcome<AvailabilityDto, ConsoleError> = apiCall {
        client.get(ConsolePaths.AVAILABILITY) {
            parameter("target", target)
            parameter("from", from)
            parameter("to", to)
            parameter("bucket", bucketSec)
            restaurantId?.let { parameter("restaurant", it) }
        }
    }
}

class AvailabilityRepositoryImpl(private val api: AvailabilityApi) : AvailabilityRepository {
    override suspend fun load(
        target: AvailabilityTarget,
        from: Long,
        to: Long,
        bucketSec: Int,
        restaurantId: String?,
    ): Outcome<AvailabilityMap, ConsoleError> = api.load(target.wire, from, to, bucketSec, restaurantId).map { dto ->
        AvailabilityMap(
            target = AvailabilityTarget.entries.firstOrNull { it.wire == dto.target } ?: target,
            from = dto.from,
            to = dto.to,
            bucketSec = dto.bucketSec,
            rows = dto.restaurants.map { r ->
                RestaurantAvailability(
                    restaurantId = r.restaurant.id,
                    code = r.restaurant.code,
                    name = r.restaurant.name,
                    buckets = r.buckets.map { AvailabilityBucket(it.ts, it.upRatio, it.p95Ms, it.samples) }.sortedBy { it.ts },
                    incidents = r.incidents.map { AvailabilityIncident(it.id, it.kind, it.from, it.to) },
                )
            }.sortedBy { it.name },
        )
    }
}
